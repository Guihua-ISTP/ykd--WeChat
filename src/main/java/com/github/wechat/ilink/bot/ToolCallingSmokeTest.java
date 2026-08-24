package com.github.wechat.ilink.bot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.wechat.ilink.bot.config.AppConfig;
import com.github.wechat.ilink.bot.llm.QwenClient;
import com.github.wechat.ilink.bot.memory.ConversationMemoryStore.Turn;
import com.github.wechat.ilink.bot.tool.CalculatorTool;
import com.github.wechat.ilink.bot.tool.ToolRegistry;
import com.github.wechat.ilink.bot.tool.WeatherTool;
import com.github.wechat.ilink.bot.weather.Weather;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Isolated real-model Function Calling check; it does not contact WeChat. */
public final class ToolCallingSmokeTest {
  private static final Logger log = LoggerFactory.getLogger(ToolCallingSmokeTest.class);

  private ToolCallingSmokeTest() {}

  public static void main(String[] args) throws Exception {
    AppConfig config = AppConfig.fromEnvironment();
    ObjectMapper objectMapper = new ObjectMapper();
    ToolRegistry registry =
        new ToolRegistry(
            objectMapper,
            List.of(
                new WeatherTool(new Weather(config), objectMapper),
                new CalculatorTool(objectMapper)));
    String prompt =
        args.length == 0
            ? "请查询宣城市当前天气，并使用计算器计算 (12+8)*3；最后简洁汇总两个结果。"
            : String.join(" ", args);
    QwenClient.ToolChatResult result =
        new QwenClient(config).chatWithTools(List.of(), prompt, registry);
    Set<String> called =
        result.executions().stream().map(QwenClient.ToolExecution::name).collect(Collectors.toSet());
    if (args.length == 0 && !called.containsAll(Set.of("weather_query", "calculator"))) {
      throw new IllegalStateException("Expected both tools, but model called: " + called);
    }
    log.info("Tool smoke test succeeded; calledTools={}; answer={}", called, result.answer());

    if (args.length == 0) {
      QwenClient.ToolChatResult followUp =
          new QwenClient(config)
              .chatWithTools(List.of(new Turn(prompt, result.answer())), "那苏州市呢？", registry);
      boolean weatherCalled =
          followUp.executions().stream()
              .map(QwenClient.ToolExecution::name)
              .anyMatch("weather_query"::equals);
      if (!weatherCalled) {
        throw new IllegalStateException("Weather follow-up did not call weather_query");
      }
      log.info("Tool follow-up succeeded; answer={}", followUp.answer());
    }
  }
}
