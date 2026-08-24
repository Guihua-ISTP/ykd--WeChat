# Day 1 setup

This repository contains the iLink SDK plus a minimal Bot application entry point.

## Runtime baseline

- Java: 21
- Build: Maven
- Logging: SLF4J + Logback, writing to console and `logs/ilink-bot.log`

## Configure the Qwen key safely

Copy `.env.example` to `.env` and fill in the real key locally, or set these variables in the IDEA Run Configuration. Runtime environment variables take precedence over `.env`. Keep the real key outside this repository.

```text
DASHSCOPE_API_KEY=<your key>
QWEN_MODEL=qwen3.8-max
DASHSCOPE_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode/v1
```

Run `mvn exec:java -Dexec.mainClass=com.github.wechat.ilink.bot.QwenSmokeTest`. It makes one short `/chat/completions` request and prints only the model response or a sanitized error.

## Current scope

`BotApplication` verifies startup configuration. It deliberately does not start a WeChat login or long poll yet; those changes belong to the 8.17 integration task.
