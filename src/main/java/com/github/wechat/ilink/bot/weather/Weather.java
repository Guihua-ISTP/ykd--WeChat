package com.github.wechat.ilink.bot.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.wechat.ilink.bot.config.AppConfig;
import java.io.IOException;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Retrieves accurate current conditions from WeatherAPI.com. */
public final class Weather {
  private static final String GEOCODING_URL =
      "https://geocoding-api.open-meteo.com/v1/search";
  private static final Pattern HAN_CHARACTER = Pattern.compile("[\\p{IsHan}]");
  private static final Pattern CITY_PREFIX = Pattern.compile("^(.+?市)");
  private static final Pattern ADMINISTRATIVE_SUFFIX =
      Pattern.compile("(?:特别行政区|自治州|地区|市|区|县)$");

  record ResolvedLocation(String displayName, double latitude, double longitude) {}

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
      return String.format(
          "%s当前天气：%s，%.1f℃（体感 %.1f℃），湿度 %d%%，%s风 %.1f km/h，降水 %.1f mm。%n当地时间：%s；数据更新时间：%s。%n地点解析：https://open-meteo.com/；天气数据：WeatherAPI.com。",
          place,
          condition,
          temperatureC,
          feelsLikeC,
          humidity,
          windDirection,
          windKph,
          precipitationMm,
          localTime,
          lastUpdated);
    }
  }

  private final AppConfig config;
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final OkHttpClient httpClient =
      new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(20)).build();

  public Weather(AppConfig config) {
    this.config = config;
  }

  public Report current(String location) throws IOException {
    if (location == null || location.isBlank()) {
      throw new IllegalArgumentException("weather location must not be blank");
    }
    ResolvedLocation resolved = resolveLocation(location.trim());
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
    candidates.add(normalized);
    Matcher city = CITY_PREFIX.matcher(normalized);
    if (city.find()) {
      candidates.add(city.group(1));
      candidates.add(ADMINISTRATIVE_SUFFIX.matcher(city.group(1)).replaceFirst(""));
    } else {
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
