package com.github.wechat.ilink.bot.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolRegistryTest {
  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  void exportsOpenAiDefinitionAndExecutesValidatedArguments() throws Exception {
    ToolRegistry registry =
        new ToolRegistry(objectMapper, List.of(new CalculatorTool(objectMapper)));
    var definition = registry.definitions().get(0);
    assertEquals("function", definition.path("type").asText());
    assertEquals("calculator", definition.path("function").path("name").asText());
    assertEquals(
        "object",
        definition.path("function").path("parameters").path("type").asText());

    String result = registry.execute("calculator", "{\"expression\":\"(4+6)/2\"}");
    assertTrue(result.contains("\"result\":\"5\""));
    assertThrows(
        IllegalArgumentException.class,
        () -> registry.execute("calculator", "{\"expression\":\"1+1\",\"extra\":1}"));
    assertThrows(
        IllegalArgumentException.class, () -> registry.execute("missing", "{}"));
  }
}
