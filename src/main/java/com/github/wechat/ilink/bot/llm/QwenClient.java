package com.github.wechat.ilink.bot.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.wechat.ilink.bot.config.AppConfig;
import com.github.wechat.ilink.bot.memory.ConversationMemoryStore.Turn;
import java.io.IOException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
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
    this(
        config,
        new OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(20))
            .readTimeout(Duration.ofSeconds(90))
            .writeTimeout(Duration.ofSeconds(90))
            .callTimeout(Duration.ofSeconds(90))
            .build());
  }

  QwenClient(AppConfig config, OkHttpClient httpClient) {
    this.config = config;
    this.httpClient = httpClient;
  }

  public String smokeTest() throws IOException {
    return chat("Reply with exactly: OK");
  }

  public String chat(String userMessage) throws IOException {
    return chat(List.of(), userMessage);
  }

  public String chat(List<Turn> history, String userMessage) throws IOException {
    if (userMessage == null || userMessage.isBlank()) {
      throw new IllegalArgumentException("user message must not be blank");
    }
    ObjectNode requestBody = newRequestBody(history);
    requestBody
        .withArray("messages")
        .addObject()
        .put("role", "user")
        .put("content", userMessage);
    return execute(requestBody);
  }

  /** Uses the configured vision-capable Qwen model to describe an image and extract visible text. */
  public String chatWithImage(byte[] imageBytes, String mimeType, String userPrompt) throws IOException {
    return chatWithImage(List.of(), imageBytes, mimeType, userPrompt);
  }

  public String chatWithImage(
      List<Turn> history, byte[] imageBytes, String mimeType, String userPrompt) throws IOException {
    if (imageBytes == null || imageBytes.length == 0) {
      throw new IllegalArgumentException("image bytes must not be empty");
    }
    if (mimeType == null || !mimeType.startsWith("image/")) {
      throw new IllegalArgumentException("an image MIME type is required");
    }
    if (userPrompt == null || userPrompt.isBlank()) {
      throw new IllegalArgumentException("image prompt must not be blank");
    }
    ObjectNode requestBody = newRequestBody(history);
    ArrayNode content =
        requestBody.withArray("messages").addObject().put("role", "user").putArray("content");
    content.addObject().put("type", "text").put("text", userPrompt);
    content
        .addObject()
        .put("type", "image_url")
        .putObject("image_url")
        .put("url", "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(imageBytes));
    return execute(requestBody);
  }

  private ObjectNode newRequestBody(List<Turn> history) {
    ObjectNode requestBody = objectMapper.createObjectNode();
    requestBody.put("model", config.getQwenModel());
    requestBody.put("stream", false);
    ArrayNode messages = requestBody.putArray("messages");
    messages
        .addObject()
        .put("role", "system")
        .put("content", config.getWeChatSystemPrompt());
    if (history != null) {
      for (Turn turn : history) {
        if (turn == null) {
          continue;
        }
        messages.addObject().put("role", "user").put("content", turn.user());
        messages.addObject().put("role", "assistant").put("content", turn.assistant());
      }
    }
    return requestBody;
  }

  private String execute(ObjectNode requestBody) throws IOException {
    String requestJson = objectMapper.writeValueAsString(requestBody);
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
