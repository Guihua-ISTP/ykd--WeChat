package com.github.wechat.ilink.bot;

import com.github.wechat.ilink.bot.config.AppConfig;
import com.github.wechat.ilink.bot.llm.QwenClient;
import com.github.wechat.ilink.sdk.ILinkClient;
import com.github.wechat.ilink.sdk.core.config.ILinkConfig;
import com.github.wechat.ilink.sdk.core.listener.OnLoginListener;
import com.github.wechat.ilink.sdk.core.listener.OnMessageListener;
import com.github.wechat.ilink.sdk.core.login.LoginContext;
import com.github.wechat.ilink.sdk.core.model.MessageItem;
import com.github.wechat.ilink.sdk.core.model.WeixinMessage;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manual iLink login and message-loop entry point.
 *
 * <p>It receives messages by default. Set WECHAT_AUTO_REPLY_ENABLED=true only after confirming
 * that your account can receive messages through iLink.
 */
public final class WeChatBotApplication {
  private static final Logger log = LoggerFactory.getLogger(WeChatBotApplication.class);

  private WeChatBotApplication() {}

  public static void main(String[] args) throws Exception {
    AppConfig appConfig = AppConfig.fromEnvironment();
    AtomicReference<ILinkClient> clientRef = new AtomicReference<ILinkClient>();
    ILinkConfig iLinkConfig = ILinkConfig.builder().heartbeatEnabled(false).build();

    try (ILinkClient client =
        ILinkClient.builder()
            .config(iLinkConfig)
            .onLogin(
                new OnLoginListener() {
                  @Override
                  public void onLoginSuccess(LoginContext context) {
                    log.info("WeChat iLink login succeeded; botId={}", context.getBotId());
                  }

                  @Override
                  public void onLoginFailure(Throwable throwable) {
                    log.error("WeChat iLink login failed: {}", throwable.getMessage());
                  }
                })
            .onMessage(new MessageLogger(clientRef, appConfig))
            .build()) {
      clientRef.set(client);
      loginUntilAuthorized(client);
      log.info("Listening for WeChat messages. Stop this process with Ctrl+C when finished.");

      while (!Thread.currentThread().isInterrupted()) {
        client.getUpdates();
      }
    }
  }

  private static void loginUntilAuthorized(ILinkClient client) throws Exception {
    while (true) {
      String qrCodeContent = client.executeLogin();
      QrCodePresenter.present(qrCodeContent);
      log.info("Use WeChat to scan and confirm the login QR code; waiting for authorization.");
      try {
        client.getLoginFuture().get();
        return;
      } catch (ExecutionException e) {
        Throwable cause = e.getCause();
        log.warn(
            "Login QR code was not confirmed ({}); requesting a new QR code.",
            cause == null ? "unknown failure" : cause.getMessage());
      }
    }
  }

  private static final class MessageLogger implements OnMessageListener {
    private final AtomicReference<ILinkClient> clientRef;
    private final AppConfig appConfig;
    private final QwenClient qwenClient;

    private MessageLogger(AtomicReference<ILinkClient> clientRef, AppConfig appConfig) {
      this.clientRef = clientRef;
      this.appConfig = appConfig;
      this.qwenClient = new QwenClient(appConfig);
    }

    @Override
    public void onMessages(List<WeixinMessage> messages) {
      for (WeixinMessage message : messages) {
        String sender = message.getFrom_user_id();
        String text = readText(message);
        MessageItem image = findImage(message);
        log.info(
            "Received WeChat message: fromUserId={}, type={}",
            sender,
            text != null ? "text" : image != null ? "image" : "unsupported");
        if (!isReplyableIncomingMessage(sender) || (text == null && image == null)) {
          continue;
        }
        try {
          ILinkClient client = clientRef.get();
          if (client != null) {
            String reply = replyFor(client, text, image);
            client.sendText(sender, reply);
            log.info(
                "Sent {} reply to userId={}",
                appConfig.isWeChatLlmReplyEnabled() ? (image != null ? "vision LLM" : "LLM") : "fixed verification",
                sender);
          }
        } catch (Exception e) {
          log.error("Failed to send WeChat reply to userId={}: {}", sender, e.getMessage());
        }
      }
    }

    private String replyFor(ILinkClient client, String text, MessageItem image) throws Exception {
      if (!appConfig.isWeChatLlmReplyEnabled()) {
        return appConfig.getWeChatAutoReplyText();
      }
      if (image == null) {
        return qwenClient.chat(text);
      }
      long downloadStartedAt = System.nanoTime();
      byte[] imageBytes = client.downloadImageFromMessageItem(image);
      long downloadMillis = (System.nanoTime() - downloadStartedAt) / 1_000_000L;
      String mimeType = detectImageMimeType(imageBytes);
      log.info(
          "Downloaded WeChat image: bytes={}, mimeType={}, elapsedMs={}",
          imageBytes.length,
          mimeType,
          downloadMillis);
      long visionStartedAt = System.nanoTime();
      String reply =
          qwenClient.chatWithImage(
              imageBytes,
              mimeType,
              "请简洁描述图片内容。若图片包含清晰可辨的文字，请准确提取文字；若文字模糊或无法识别，请明确说明。");
      log.info("Vision model completed: elapsedMs={}", (System.nanoTime() - visionStartedAt) / 1_000_000L);
      return reply;
    }

    private static String readText(WeixinMessage message) {
      if (message.getItem_list() == null) {
        return null;
      }
      for (MessageItem item : message.getItem_list()) {
        if (item.getText_item() != null) {
          return item.getText_item().getText();
        }
      }
      return null;
    }

    private static MessageItem findImage(WeixinMessage message) {
      if (message.getItem_list() == null) {
        return null;
      }
      for (MessageItem item : message.getItem_list()) {
        if (item.getImage_item() != null) {
          return item;
        }
      }
      return null;
    }

    private static String detectImageMimeType(byte[] bytes) {
      if (startsWith(bytes, 0x89, 0x50, 0x4E, 0x47)) {
        return "image/png";
      }
      if (startsWith(bytes, 0xFF, 0xD8, 0xFF)) {
        return "image/jpeg";
      }
      if (startsWith(bytes, 'G', 'I', 'F', '8')) {
        return "image/gif";
      }
      if (bytes.length >= 12
          && bytes[0] == 'R'
          && bytes[1] == 'I'
          && bytes[2] == 'F'
          && bytes[3] == 'F'
          && bytes[8] == 'W'
          && bytes[9] == 'E'
          && bytes[10] == 'B'
          && bytes[11] == 'P') {
        return "image/webp";
      }
      log.warn("Unknown image format; submitting it as JPEG to the vision model");
      return "image/jpeg";
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
      if (bytes.length < prefix.length) {
        return false;
      }
      for (int index = 0; index < prefix.length; index++) {
        if ((bytes[index] & 0xFF) != prefix[index]) {
          return false;
        }
      }
      return true;
    }

    private boolean isReplyableIncomingMessage(String sender) {
      if (!appConfig.isWeChatAutoReplyEnabled() || sender == null || sender.isBlank()) {
        return false;
      }
      ILinkClient client = clientRef.get();
      if (client == null || client.getLoginContext() == null) {
        return false;
      }
      if (sender.equals(client.getLoginContext().getBotId())) {
        log.debug("Ignored the Bot's own outbound message");
        return false;
      }
      return true;
    }
  }
}
