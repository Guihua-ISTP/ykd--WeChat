package com.github.wechat.ilink.bot.intent;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deterministic first-pass intent recognition for commands and weather requests. */
public final class IntentRecognizer {
  public enum Intent {
    WEATHER,
    CLEAR_MEMORY,
    CHAT
  }

  public record Result(Intent intent, String location) {}

  private static final Pattern WEATHER_SUFFIX =
      Pattern.compile(
          "^(?:帮我|请|麻烦)?(?:查|查询|看看|看)?(?:一下)?\\s*([^，。！？?]*?)(?:今天|现在|当前|明天)?(?:的)?(?:天气|气温|温度)(?:怎么样|如何|情况|是多少)?[？?。！!]*$");
  private static final Pattern RAIN =
      Pattern.compile("^(?:帮我|请)?(?:查|看看)?(?:一下)?\\s*([^，。！？?]+?)(?:今天|明天|现在)?(?:会不会|会|有)?下雨[吗么？?]*$");

  public Result recognize(String text) {
    if (text == null || text.isBlank()) {
      return new Result(Intent.CHAT, null);
    }
    String normalized = text.trim().toLowerCase(Locale.ROOT);
    if ("/new".equals(normalized) || "清除记忆".equals(normalized) || "重新开始".equals(normalized)) {
      return new Result(Intent.CLEAR_MEMORY, null);
    }
    Matcher weather = WEATHER_SUFFIX.matcher(normalized);
    if (weather.matches()) {
      return new Result(Intent.WEATHER, cleanLocation(weather.group(1)));
    }
    Matcher rain = RAIN.matcher(normalized);
    if (rain.matches()) {
      return new Result(Intent.WEATHER, cleanLocation(rain.group(1)));
    }
    return new Result(Intent.CHAT, null);
  }

  private static String cleanLocation(String value) {
    if (value == null) return null;
    String location = value.trim().replaceFirst("^(查|查询|看看|看)", "").trim();
    return location.isBlank() ? null : location;
  }
}
