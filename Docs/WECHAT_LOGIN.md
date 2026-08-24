# 微信 iLink 登录与收发验证

## 先决条件

- IDEA、Maven 都使用 Java 21。
- 网络可访问 `ilinkai.weixin.qq.com`。
- 你使用自己的微信在手机端扫描和确认授权。

## 第一次登录

1. 保持 `.env` 中 `WECHAT_AUTO_REPLY_ENABLED=false`。
2. 在 IDEA 运行 `com.github.wechat.ilink.bot.WeChatBotApplication`。
3. 控制台会输出二维码 URL，或在本地生成 `runtime/ilink-login-qrcode.png`。二维码过期时，程序会自动申请下一张，无需重启程序。
4. 用手机微信扫码并确认授权，控制台应出现 `WeChat iLink login succeeded`。
5. 用另一微信账号给 Bot 发一条文本，控制台应出现 `Received WeChat message`。

## 验证发送

将 `.env` 中的 `WECHAT_AUTO_REPLY_ENABLED` 改为 `true`，重新运行程序。收到文本后，程序会回一条固定文本，用于验证上行和下行链路。程序会过滤 Bot 自己的出站消息和非文本消息，避免回声循环。

## 已知限制

- 二维码可能过期，重新运行程序即可获取新的二维码。
- 现有 SDK 只显式处理等待、已扫码、已确认和过期状态。若微信要求额外配对码或显示已绑定重定向，程序可能超时，需要补充对应协议分支。
- 登录凭据暂不落盘；每次重启先重新扫码，避免本地保存敏感 token。
- 本地 `.env` 使用 UTF-8 读取；SDK 会显式声明 UTF-8，并把出站 JSON 的中文转为 Unicode 转义，避免乱码。
