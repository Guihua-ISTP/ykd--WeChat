package com.github.wechat.ilink.bot.config;

/** Loads runtime settings from environment variables; credentials never belong in source control. */
public final class AppConfig {
  public static final String DEFAULT_DASHSCOPE_BASE_URL =
      "https://dashscope.aliyuncs.com/compatible-mode/v1";

  private final String dashscopeApiKey;
  private final String qwenModel;
  private final String dashscopeBaseUrl;

  private AppConfig(String dashscopeApiKey, String qwenModel, String dashscopeBaseUrl) {
    this.dashscopeApiKey = dashscopeApiKey;
    this.qwenModel = qwenModel;
    this.dashscopeBaseUrl = dashscopeBaseUrl;
  }

  public static AppConfig fromEnvironment() {
    return new AppConfig(
        value("DASHSCOPE_API_KEY", null),
        value("QWEN_MODEL", "qwen3.8-max"),
        value("DASHSCOPE_BASE_URL", DEFAULT_DASHSCOPE_BASE_URL));
  }

  public boolean hasDashscopeApiKey() {
    return dashscopeApiKey != null && !dashscopeApiKey.isEmpty();
  }

  public String requireDashscopeApiKey() {
    if (!hasDashscopeApiKey()) {
      throw new IllegalStateException("DASHSCOPE_API_KEY is required; configure it outside the project");
    }
    return dashscopeApiKey;
  }

  public String getQwenModel() {
    return qwenModel;
  }

  public String getDashscopeBaseUrl() {
    return dashscopeBaseUrl;
  }

  private static String value(String name, String defaultValue) {
    String value = System.getenv(name);
    if (value == null || value.trim().isEmpty()) {
      return defaultValue;
    }
    return value.trim();
  }
}
