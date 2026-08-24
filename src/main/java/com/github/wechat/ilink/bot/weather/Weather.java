package com.github.wechat.ilink.bot.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.wechat.ilink.bot.config.AppConfig;
import java.io.IOException;
import java.time.Duration;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Retrieves accurate current conditions from WeatherAPI.com. */
public final class Weather {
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
          "%s当前天气：%s，%.1f℃（体感 %.1f℃），湿度 %d%%，%s风 %.1f km/h，降水 %.1f mm。%n当地时间：%s；数据更新时间：%s。",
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
    HttpUrl base = HttpUrl.parse(config.getWeatherApiBaseUrl() + "/current.json");
    if (base == null) {
      throw new IOException("Invalid WEATHER_API_BASE_URL");
    }
    HttpUrl url =
        base.newBuilder()
            .addQueryParameter("key", config.requireWeatherApiKey())
            .addQueryParameter("q", location.trim())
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
      return parseReport(body, location.trim());
    }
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
