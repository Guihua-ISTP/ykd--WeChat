package com.github.wechat.ilink.bot.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.wechat.ilink.bot.config.AppConfig;
import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Retrieves current conditions from Seniverse with a WeatherAPI fallback. */
public final class Weather {
  private static final String GEOCODING_URL =
      "https://geocoding-api.open-meteo.com/v1/search";
  private static final Pattern HAN_CHARACTER = Pattern.compile("[\\p{IsHan}]");
  private static final Pattern CITY_PREFIX = Pattern.compile("^(.+?市)");
  private static final Pattern ADMINISTRATIVE_SUFFIX =
      Pattern.compile("(?:特别行政区|自治州|地区|市|区|县)$");
  private static final Object SENIVERSE_RATE_LOCK = new Object();
  private static final long WEATHER_CACHE_MILLIS = Duration.ofMinutes(10).toMillis();
  private static long nextSeniverseRequestAt;

  record ResolvedLocation(String displayName, double latitude, double longitude) {}

  record CachedReport(Report report, long expiresAt) {}

  public record Report(
      String place,
      String localTime,
      String condition,
      double temperatureC,
      double feelsLikeC,
      int humidity,
      double windKph,
      String windDirection,
      double precipitationMm,
      String lastUpdated) {
    public String toChineseText() {
      StringBuilder text =
          new StringBuilder(String.format(Locale.ROOT, "%s当前天气：%s，%.1f℃", place, condition, temperatureC));
      if (!Double.isNaN(feelsLikeC)) {
        text.append(String.format(Locale.ROOT, "（体感 %.1f℃）", feelsLikeC));
      }
      if (humidity >= 0) text.append("，湿度 ").append(humidity).append('%');
      if (!Double.isNaN(windKph)) {
        text.append(String.format(Locale.ROOT, "，%s风 %.1f km/h", windDirection, windKph));
      }
      if (!Double.isNaN(precipitationMm)) {
        text.append(String.format(Locale.ROOT, "，降水 %.1f mm", precipitationMm));
      }
      text.append('。');
      if (localTime != null && !localTime.isBlank()) text.append("\n当地时间：").append(localTime).append('。');
      if (lastUpdated != null && !lastUpdated.isBlank()) {
        text.append("\n数据更新时间：").append(lastUpdated).append('。');
      }
      return text.toString();
    }
  }

  private final AppConfig config;
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final ConcurrentHashMap<String, CachedReport> reportCache = new ConcurrentHashMap<>();
  private final OkHttpClient httpClient =
      new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(20)).build();

  public Weather(AppConfig config) {
    this.config = config;
  }

  public Report current(String location) throws IOException {
    if (location == null || location.isBlank()) {
      throw new IllegalArgumentException("weather location must not be blank");
    }
    String normalizedLocation = location.trim();
    CachedReport cached = reportCache.get(normalizedLocation);
    if (cached != null && cached.expiresAt() >= System.currentTimeMillis()) {
      return cached.report();
    }
    if (cached != null) reportCache.remove(normalizedLocation, cached);

    IOException seniverseFailure = null;
    if (config.hasSeniverseApiKey()) {
      try {
        return cache(normalizedLocation, currentFromSeniverse(normalizedLocation));
      } catch (IOException e) {
        seniverseFailure = e;
      }
    }
    if (config.hasWeatherApiKey()) {
      return cache(normalizedLocation, currentFromWeatherApi(normalizedLocation));
    }
    if (seniverseFailure != null) throw seniverseFailure;
    throw new IOException("没有可用的天气服务密钥");
  }

  private Report currentFromSeniverse(String location) throws IOException {
    IOException notFound = null;
    for (String candidate : locationCandidates(location)) {
      HttpUrl base = HttpUrl.parse(config.getSeniverseApiBaseUrl() + "/weather/now.json");
      if (base == null) throw new IOException("Invalid SENIVERSE_API_BASE_URL");
      HttpUrl url =
          base.newBuilder()
              .addQueryParameter("key", config.requireSeniverseApiKey())
              .addQueryParameter("location", candidate)
              .addQueryParameter("language", "zh-Hans")
              .addQueryParameter("unit", "c")
              .build();
      Request request = new Request.Builder().url(url).get().build();
      synchronized (SENIVERSE_RATE_LOCK) {
        waitForSeniverseRateLimit();
        try (Response response = httpClient.newCall(request).execute()) {
          nextSeniverseRequestAt = System.currentTimeMillis() + 1_000L;
        ResponseBody responseBody = response.body();
        String body = responseBody == null ? "" : responseBody.string();
        if (!response.isSuccessful()) {
          throw new IOException("心知天气请求失败：HTTP " + response.code());
        }
        JsonNode root = objectMapper.readTree(body);
        if (root.has("status_code")) {
          String code = root.path("status_code").asText();
          if ("AP010010".equals(code)) {
            notFound = new IOException("心知天气未找到地点“" + candidate + "”");
            continue;
          }
          throw new IOException(
              "心知天气请求失败：" + root.path("status").asText("错误码 " + code));
        }
        return parseSeniverseReport(body, candidate);
        }
      }
    }
    throw notFound == null ? new IOException("心知天气未找到地点“" + location + "”") : notFound;
  }

  private Report cache(String location, Report report) {
    if (reportCache.size() >= 500) reportCache.clear();
    reportCache.put(
        location, new CachedReport(report, System.currentTimeMillis() + WEATHER_CACHE_MILLIS));
    return report;
  }

  private static void waitForSeniverseRateLimit() throws IOException {
    long delay = nextSeniverseRequestAt - System.currentTimeMillis();
    if (delay <= 0) return;
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IOException("心知天气请求被中断", e);
    }
  }

  private Report currentFromWeatherApi(String location) throws IOException {
    ResolvedLocation resolved = resolveLocation(location);
    HttpUrl base = HttpUrl.parse(config.getWeatherApiBaseUrl() + "/current.json");
    if (base == null) {
      throw new IOException("Invalid WEATHER_API_BASE_URL");
    }
    HttpUrl url =
        base.newBuilder()
            .addQueryParameter("key", config.requireWeatherApiKey())
            .addQueryParameter(
                "q", String.format(Locale.ROOT, "%.5f,%.5f", resolved.latitude(), resolved.longitude()))
            .addQueryParameter("lang", "zh")
            .addQueryParameter("aqi", "no")
            .build();
    Request request = new Request.Builder().url(url).get().build();
    try (Response response = httpClient.newCall(request).execute()) {
      ResponseBody responseBody = response.body();
      String body = responseBody == null ? "" : responseBody.string();
      if (!response.isSuccessful()) {
        JsonNode error = objectMapper.readTree(body).path("error").path("message");
        String message = error.isTextual() ? error.asText() : "HTTP " + response.code();
        throw new IOException("WeatherAPI query failed: " + message);
      }
      Report report = parseReport(body, resolved.displayName());
      return new Report(
          resolved.displayName(),
          report.localTime(),
          report.condition(),
          report.temperatureC(),
          report.feelsLikeC(),
          report.humidity(),
          report.windKph(),
          report.windDirection(),
          report.precipitationMm(),
          report.lastUpdated());
    }
  }

  Report parseSeniverseReport(String body, String fallbackLocation) throws IOException {
    JsonNode result = objectMapper.readTree(body).path("results").path(0);
    JsonNode location = result.path("location");
    JsonNode now = result.path("now");
    if (location.isMissingNode() || now.isMissingNode()) {
      throw new IOException("心知天气响应缺少 location 或 now");
    }
    String place = compactSeniversePath(location.path("path").asText());
    if (place.isBlank()) place = location.path("name").asText(fallbackLocation);
    String lastUpdate = result.path("last_update").asText();
    return new Report(
        place,
        "",
        now.path("text").asText("未知"),
        now.path("temperature").asDouble(),
        Double.NaN,
        -1,
        Double.NaN,
        "",
        Double.NaN,
        lastUpdate);
  }

  static String compactSeniversePath(String path) {
    if (path == null || path.isBlank()) return "";
    LinkedHashSet<String> parts = new LinkedHashSet<>();
    for (String part : path.split(",")) {
      String trimmed = part.trim();
      if (!trimmed.isBlank() && !"中国".equals(trimmed)) parts.add(trimmed);
    }
    java.util.List<String> ordered = new java.util.ArrayList<>(parts);
    java.util.Collections.reverse(ordered);
    return String.join(" ", ordered);
  }

  ResolvedLocation resolveLocation(String query) throws IOException {
    boolean chineseQuery = HAN_CHARACTER.matcher(query).find();
    for (String candidate : locationCandidates(query)) {
      HttpUrl base = HttpUrl.parse(GEOCODING_URL);
      if (base == null) throw new IOException("Invalid geocoding URL");
      HttpUrl.Builder url =
          base.newBuilder()
              .addQueryParameter("name", candidate)
              .addQueryParameter("count", "5")
              .addQueryParameter("language", "zh");
      if (chineseQuery) {
        url.addQueryParameter("countryCode", "CN");
      }
      Request request = new Request.Builder().url(url.build()).get().build();
      try (Response response = httpClient.newCall(request).execute()) {
        ResponseBody responseBody = response.body();
        String body = responseBody == null ? "" : responseBody.string();
        if (!response.isSuccessful()) {
          throw new IOException("Location lookup failed: HTTP " + response.code());
        }
        JsonNode results = objectMapper.readTree(body).path("results");
        if (!results.isArray()) continue;
        for (JsonNode result : results) {
          if (chineseQuery && !"CN".equalsIgnoreCase(result.path("country_code").asText())) {
            continue;
          }
          String name = result.path("name").asText(candidate);
          String admin1 = result.path("admin1").asText();
          String displayName = admin1.isBlank() || admin1.equals(name) ? name : admin1 + " " + name;
          return new ResolvedLocation(
              displayName, result.path("latitude").asDouble(), result.path("longitude").asDouble());
        }
      }
    }
    throw new IOException("未找到地点“" + query + "”，请提供城市名，例如“常州市”或“苏州”");
  }

  static Set<String> locationCandidates(String query) {
    String normalized = query == null ? "" : query.trim().replaceAll("\\s+", "");
    LinkedHashSet<String> candidates = new LinkedHashSet<>();
    if (normalized.isBlank()) return candidates;
    Matcher city = CITY_PREFIX.matcher(normalized);
    if (city.find()) {
      candidates.add(city.group(1));
      candidates.add(ADMINISTRATIVE_SUFFIX.matcher(city.group(1)).replaceFirst(""));
      candidates.add(normalized);
    } else {
      candidates.add(normalized);
      candidates.add(ADMINISTRATIVE_SUFFIX.matcher(normalized).replaceFirst(""));
    }
    candidates.remove("");
    return candidates;
  }

  Report parseReport(String body, String fallbackLocation) throws IOException {
      JsonNode root = objectMapper.readTree(body);
      JsonNode locationNode = root.path("location");
      JsonNode current = root.path("current");
      if (locationNode.isMissingNode() || current.isMissingNode()) {
        throw new IOException("WeatherAPI response is missing location or current conditions");
      }
      String place = locationNode.path("name").asText(fallbackLocation);
      String region = locationNode.path("region").asText();
      if (!region.isBlank() && !region.equalsIgnoreCase(place)) {
        place = region + " " + place;
      }
      return new Report(
          place,
          locationNode.path("localtime").asText(),
          current.path("condition").path("text").asText("未知"),
          current.path("temp_c").asDouble(),
          current.path("feelslike_c").asDouble(),
          current.path("humidity").asInt(),
          current.path("wind_kph").asDouble(),
          current.path("wind_dir").asText(),
          current.path("precip_mm").asDouble(),
          current.path("last_updated").asText());
  }
}
