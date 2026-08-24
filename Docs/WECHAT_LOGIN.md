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

授权成功后，程序会把登录凭据、消息同步游标和各用户最新的 `context_token` 保存到被 Git 忽略的 `runtime/wechat-session.json`。该文件包含敏感凭据，只允许当前系统用户读写，严禁提交或发送给他人。

## 后续启动

后续运行会自动加载 `runtime/wechat-session.json`，有效期内无需再次扫码。服务端明确返回会话过期后，程序会删除失效凭据；下一次启动需要重新扫码。

## 验证发送

将 `.env` 中的 `WECHAT_AUTO_REPLY_ENABLED` 改为 `true`。程序会过滤 Bot 自己的出站消息，并按文本、图片和语音类型路由。

## 已知限制

- 首次登录的二维码可能过期；程序会在未授权期间自动获取下一张。
- 现有 SDK 只显式处理等待、已扫码、已确认和过期状态。若微信要求额外配对码或显示已绑定重定向，程序可能超时，需要补充对应协议分支。
- 本地 `.env` 使用 UTF-8 读取；SDK 会显式声明 UTF-8，并把出站 JSON 的中文转为 Unicode 转义，避免乱码。
