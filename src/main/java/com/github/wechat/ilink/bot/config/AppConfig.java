package com.github.wechat.ilink.bot.config;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Loads runtime settings from environment variables; credentials never belong in source control. */
public final class AppConfig {
  public static final String DEFAULT_DASHSCOPE_BASE_URL =
      "https://dashscope.aliyuncs.com/compatible-mode/v1";

  private final String dashscopeApiKey;
  private final String qwenModel;
  private final String dashscopeBaseUrl;
  private AppConfig(
      String dashscopeApiKey, String qwenModel, String dashscopeBaseUrl) {
    this.dashscopeApiKey = dashscopeApiKey;
    this.qwenModel = qwenModel;
    this.dashscopeBaseUrl = dashscopeBaseUrl;
  }

  public static AppConfig fromEnvironment() {
    Properties localProperties = loadLocalProperties();
    return new AppConfig(
        value("DASHSCOPE_API_KEY", null, localProperties),
        value("QWEN_MODEL", "qwen3.8-max", localProperties),
        value("DASHSCOPE_BASE_URL", DEFAULT_DASHSCOPE_BASE_URL, localProperties));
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

  public boolean isWeChatAutoReplyEnabled() {
    return Boolean.parseBoolean(value("WECHAT_AUTO_REPLY_ENABLED", "false", loadLocalProperties()));
  }

  public String getWeChatAutoReplyText() {
    return value("WECHAT_AUTO_REPLY_TEXT", "已收到你的消息，微信收发链路正常。", loadLocalProperties());
  }

  public boolean isWeChatLlmReplyEnabled() {
    return Boolean.parseBoolean(value("WECHAT_LLM_REPLY_ENABLED", "false", loadLocalProperties()));
  }

  public String getWeChatSystemPrompt() {
    return value(
        "WECHAT_SYSTEM_PROMPT",
        "你是一个微信助手。请使用简洁、自然的中文回答用户；若信息不足，请明确说明。",
        loadLocalProperties());
  }

  private static String value(String name, String defaultValue, Properties localProperties) {
    String value = System.getenv(name);
    if (value != null && !value.trim().isEmpty()) {
      return value.trim();
    }
    String localValue = localProperties.getProperty(name);
    if (localValue != null && !localValue.trim().isEmpty()) {
      return localValue.trim();
    }
    return defaultValue;
  }

  private static Properties loadLocalProperties() {
    Path envFile = Path.of(".env");
    if (!Files.isRegularFile(envFile)) {
      return new Properties();
    }
    try {
      return loadProperties(envFile);
    } catch (IOException e) {
      throw new IllegalStateException("Unable to read local .env file", e);
    }
  }

  static Properties loadProperties(Path propertiesFile) throws IOException {
    Properties properties = new Properties();
    try (Reader reader = Files.newBufferedReader(propertiesFile, StandardCharsets.UTF_8)) {
      properties.load(reader);
    }
    return properties;
  }
}
