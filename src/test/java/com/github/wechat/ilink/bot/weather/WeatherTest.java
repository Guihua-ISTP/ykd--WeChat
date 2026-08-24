package com.github.wechat.ilink.bot.weather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.wechat.ilink.bot.config.AppConfig;
import org.junit.jupiter.api.Test;

class WeatherTest {
  @Test
  void parsesAndFormatsCurrentConditions() throws Exception {
    String json =
        """
        {
          "location": {"name":"Beijing","region":"Beijing","localtime":"2026-08-24 14:00"},
          "current": {
            "last_updated":"2026-08-24 13:45", "temp_c":31.2, "feelslike_c":34.0,
            "condition":{"text":"晴"}, "humidity":55, "wind_kph":12.2,
            "wind_dir":"NE", "precip_mm":0.0
          }
        }
        """;
    Weather.Report report = new Weather(AppConfig.fromEnvironment()).parseReport(json, "北京");
    assertEquals("Beijing", report.place());
    assertEquals("晴", report.condition());
    assertTrue(report.toChineseText().contains("31.2℃"));
  }

  @Test
  void createsCityFallbackCandidatesForChineseDistrict() {
    assertEquals(
        java.util.List.of("常州市新北区", "常州市", "常州"),
        Weather.locationCandidates("常州市新北区").stream().toList());
  }
}
