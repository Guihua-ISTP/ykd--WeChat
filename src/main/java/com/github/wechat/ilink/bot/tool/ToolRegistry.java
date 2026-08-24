package com.github.wechat.ilink.bot.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** Registers tools, exports OpenAI-compatible definitions, validates arguments, and executes calls. */
public final class ToolRegistry {
  private final ObjectMapper objectMapper;
  private final Map<String, BotTool> tools = new LinkedHashMap<>();

  public ToolRegistry(ObjectMapper objectMapper, Collection<? extends BotTool> registeredTools) {
    this.objectMapper = objectMapper;
    for (BotTool tool : registeredTools) {
      if (tool == null || tool.name() == null || tool.name().isBlank()) {
        throw new IllegalArgumentException("tool name must not be blank");
      }
      if (tools.putIfAbsent(tool.name(), tool) != null) {
        throw new IllegalArgumentException("duplicate tool name: " + tool.name());
      }
    }
  }

  public ArrayNode definitions() {
    ArrayNode definitions = objectMapper.createArrayNode();
    for (BotTool tool : tools.values()) {
      ObjectNode function = definitions.addObject().put("type", "function").putObject("function");
      function.put("name", tool.name());
      function.put("description", tool.description());
      function.set("parameters", tool.parametersSchema());
    }
    return definitions;
  }

  public String execute(String name, String argumentsJson) throws Exception {
    BotTool tool = tools.get(name);
    if (tool == null) throw new IllegalArgumentException("unknown tool: " + name);
    JsonNode arguments = objectMapper.readTree(argumentsJson == null ? "{}" : argumentsJson);
    JsonSchemaValidator.validate(tool.parametersSchema(), arguments);
    return tool.execute(arguments);
  }

  public int size() {
    return tools.size();
  }
}
