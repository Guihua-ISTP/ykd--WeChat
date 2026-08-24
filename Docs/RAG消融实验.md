# RAG 消融实验

## 实验目的

使用同一个项目专属问题，对比关闭和开启 RAG 时的模型回答，验证检索资料是否提高项目事实准确度。

测试问题：

```text
这个项目把微信登录会话保存在哪个文件？重启后什么时候需要重新扫码？
```

## 实验设置

- 模型：`qwen3.8-max`
- RAG 关闭组：直接把原始问题交给模型
- RAG 开启组：关键词检索 Top-2 后构造增强 Prompt
- 实际命中文档：`wechat-session`
- 验收事实：文件路径为 `runtime/wechat-session.json`；会话过期并被清除后需要重新扫码

## 实验结果

| 对比项 | RAG 关闭 | RAG 开启 |
|---|---|---|
| 路由 | LLM | RAG → LLM |
| 是否获得项目资料 | 否 | 是，命中 `wechat-session` |
| 会话文件回答 | 无法确定，并猜测 `itchat.pkl`、`wxpy.pkl` 等常见文件 | 准确回答 `runtime/wechat-session.json` |
| 重新扫码条件 | 给出通用登录态解释 | 准确回答会话过期时清除文件，下次启动重新扫码 |
| 项目事实准确度 | 低 | 高 |

关闭 RAG 时，模型明确表示看不到项目代码，并根据常见微信库给出猜测。开启 RAG 后，模型准确回答本项目文件路径和会话过期处理方式。该结果说明关键词 RAG 已经能够为项目专属问题提供有效事实依据。

## 自动化验证

运行路由和检索测试：

```bash
mvn test
```

运行真实模型消融实验：

```bash
mvn -q compile exec:java -Dexec.mainClass=com.github.wechat.ilink.bot.RagAblationSmokeTest
```
