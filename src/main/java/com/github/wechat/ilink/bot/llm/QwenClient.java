package com.github.wechat.ilink.bot.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.wechat.ilink.bot.config.AppConfig;
import java.io.IOException;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Minimal client for DashScope's OpenAI-compatible chat-completions endpoint. */
public final class QwenClient {
  private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  private final AppConfig config;
  private final OkHttpClient httpClient;
  private final ObjectMapper objectMapper = new ObjectMapper();

  public QwenClient(AppConfig config) {
    this(config, new OkHttpClient());
  }

  QwenClient(AppConfig config, OkHttpClient httpClient) {
    this.config = config;
    this.httpClient = httpClient;
  }

  public String smokeTest() throws IOException {
    String requestJson =
        "{\"model\":"
            + objectMapper.writeValueAsString(config.getQwenModel())
            + ",\"messages\":[{\"role\":\"user\",\"content\":\"Reply with exactly: OK\"}],\"stream\":false}";
    Request request =
        new Request.Builder()
            .url(config.getDashscopeBaseUrl() + "/chat/completions")
            .header("Authorization", "Bearer " + config.requireDashscopeApiKey())
            .header("Content-Type", "application/json")
            .post(RequestBody.create(requestJson, JSON))
            .build();

    try (Response response = httpClient.newCall(request).execute()) {
      ResponseBody responseBody = response.body();
      String body = responseBody == null ? "" : responseBody.string();
      if (!response.isSuccessful()) {
        throw new IOException("DashScope returned HTTP " + response.code() + ": " + abbreviate(body));
      }
      JsonNode root = objectMapper.readTree(body);
      JsonNode content = root.path("choices").path(0).path("message").path("content");
      if (content.isMissingNode() || content.asText().trim().isEmpty()) {
        throw new IOException("DashScope response does not contain choices[0].message.content");
      }
      return content.asText();
    }
  }

  private static String abbreviate(String value) {
    return value.length() <= 300 ? value : value.substring(0, 300) + "...";
  }
}
