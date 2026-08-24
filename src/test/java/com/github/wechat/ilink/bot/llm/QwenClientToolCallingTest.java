package com.github.wechat.ilink.bot.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.wechat.ilink.bot.config.AppConfig;
import com.github.wechat.ilink.bot.tool.CalculatorTool;
import com.github.wechat.ilink.bot.tool.ToolRegistry;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.Test;

class QwenClientToolCallingTest {
  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void completesAssistantToolExecutionRoundTrip() throws Exception {
    try (MockWebServer server = new MockWebServer()) {
      server.enqueue(
          jsonResponse(
              """
              {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{
                "id":"call_1","type":"function","function":{
                  "name":"calculator","arguments":"{\\\"expression\\\":\\\"(2+3)*4\\\"}"
                }}]}}]}
              """));
      server.enqueue(
          jsonResponse(
              """
              {"choices":[{"message":{"role":"assistant","content":"计算结果是 20。"}}]}
              """));

      QwenClient client =
          new QwenClient(
              AppConfig.fromEnvironment(),
              new OkHttpClient(),
              server.url("/chat/completions").toString(),
              "test-key");
      ToolRegistry registry =
          new ToolRegistry(objectMapper, List.of(new CalculatorTool(objectMapper)));

      QwenClient.ToolChatResult result =
          client.chatWithTools(List.of(), "请计算 (2+3)*4", registry);

      assertEquals("计算结果是 20。", result.answer());
      assertEquals(List.of("calculator"), result.executions().stream().map(e -> e.name()).toList());

      var firstRequest =
          objectMapper.readTree(server.takeRequest().getBody().readUtf8());
      assertEquals("calculator", firstRequest.path("tools").path(0).path("function").path("name").asText());
      assertEquals("auto", firstRequest.path("tool_choice").asText());

      var secondRequest =
          objectMapper.readTree(server.takeRequest().getBody().readUtf8());
      var toolMessage = secondRequest.path("messages").get(secondRequest.path("messages").size() - 1);
      assertEquals("tool", toolMessage.path("role").asText());
      assertEquals("call_1", toolMessage.path("tool_call_id").asText());
    }
  }

  private static MockResponse jsonResponse(String body) {
    return new MockResponse()
        .setResponseCode(200)
        .addHeader("Content-Type", "application/json")
        .setBody(body);
  }
}
