# 8 月 19 日 Function Calling 与 Tool Use 学习说明

## 核心概念

大模型无法直接执行 Java 方法。Function Calling 让模型根据工具描述生成结构化调用指令，应用程序负责执行工具，再把结果交还模型整理成最终回答。

完整流程：

1. Java 将用户消息和工具定义发送给千问。
2. 千问判断是否需要工具；需要时返回 `tool_calls`，其中包含调用 ID、工具名称和 JSON 参数。
3. Java 根据工具名称查找本地实现，解析并校验参数，然后执行工具。
4. Java 使用 `role=tool`、原调用 ID 和工具结果再次请求千问。
5. 千问基于真实工具结果生成自然语言答案，微信端只展示该答案。

当前实现最多允许 5 轮工具调用，能够处理一轮返回多个调用，以及后续调用依赖前一轮结果的情况。工具执行异常也会作为结构化错误回传模型，避免原始异常栈发送给微信用户。

## JSON Schema

工具参数通过 JSON Schema 描述。当前使用的主要字段如下：

- `type`：参数整体或字段的数据类型，例如 `object`、`string`、`number`。
- `properties`：对象允许包含的字段及每个字段的 Schema。
- `description`：告诉模型字段用途和推荐格式。
- `required`：必须提供的字段名称数组。
- `minLength`：字符串最小长度。
- `enum`：字段允许值的固定集合，当前校验器已经支持。
- `additionalProperties=false`：拒绝 Schema 未声明的额外字段。

天气工具的参数定义等价于：

```json
{
  "type": "object",
  "properties": {
    "location": {
      "type": "string",
      "description": "中国城市或包含城市的区县名称",
      "minLength": 1
    }
  },
  "required": ["location"],
  "additionalProperties": false
}
```

`JsonSchemaValidator` 会在执行工具前验证参数，缺少必填项、类型错误和额外字段均会被拒绝。

## 已实现工具

### `weather_query`

- 参数：`location`。
- 数据源：心知天气。
- 功能：查询中国城市当前天气、温度和更新时间。
- 处理：完整区县无法查询时回退到所属城市，并缓存查询结果。

### `calculator`

- 参数：`expression`。
- 功能：计算包含十进制数字、括号和 `+ - * /` 的表达式。
- 安全：使用项目内递归下降解析器，不执行脚本或任意 Java 代码；包含长度限制和除零检查。

## 项目结构

- `BotTool`：统一工具接口。
- `ToolSchemas`：生成工具参数 Schema。
- `JsonSchemaValidator`：调用前参数校验。
- `ToolRegistry`：工具注册、OpenAI 格式导出、查找与执行。
- `QwenClient.chatWithTools`：完成 `tool_calls → tool result → final answer` 循环。
- `WeChatMessageRouter`：文字和语音消息统一使用工具增强的千问调用。

## 验证结果

自动化测试共 19 项，覆盖：

- JSON Schema 必填字段、类型和额外字段校验。
- 计算器优先级、括号、小数、非法表达式和除零。
- 工具定义导出、注册与执行。
- 模拟千问两轮 HTTP 请求，验证 `tool_call_id` 与 `role=tool` 回传。
- 原有微信会话、记忆、消息去重、天气和意图测试。

真实 `qwen3.8-max` 联调：

```text
用户：查询宣城市当前天气，并使用计算器计算 (12+8)*3
调用：weather_query、calculator
结果：宣城天气正常返回，计算结果为 60

用户：那苏州市呢？
调用：weather_query
结果：苏州市天气正常返回
```

隔离测试命令：

```bash
mvn -q compile exec:java \
  -Dexec.mainClass=com.github.wechat.ilink.bot.ToolCallingSmokeTest
```

参考资料：

- [阿里云百炼 Function Calling 官方文档](https://help.aliyun.com/zh/model-studio/qwen-function-calling)
- [qwen3.8-max 模型能力](https://help.aliyun.com/zh/model-studio/qwen3-8-max)

