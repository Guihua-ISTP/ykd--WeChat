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

`BotApplication` performs a minimal configuration check. The complete WeChat entry point is
`WeChatBotApplication`, which restores the local session or presents a login QR code and then starts
the long-poll message loop.

## Package and run the WeChat Bot

Build both the normal SDK JAR and the executable Bot JAR:

```bash
mvn package
```

The executable artifact is `target/wechat-ilink-sdk-2.3.3-bot.jar`. Its manifest points to
`WeChatBotApplication` and contains runtime dependencies. Keep the local `.env` in the project
working directory, then start it with:

```bash
java -jar target/wechat-ilink-sdk-2.3.3-bot.jar
```

Stop the Bot with `Ctrl+C` or the IDEA stop button.
