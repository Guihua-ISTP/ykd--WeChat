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
        log.info("Received WeChat message: fromUserId={}, text={}", sender, text == null ? "<non-text message>" : text);
        if (!isReplyableIncomingMessage(sender, text)) {
          continue;
        }
        try {
          ILinkClient client = clientRef.get();
          if (client != null) {
            String reply =
                appConfig.isWeChatLlmReplyEnabled()
                    ? qwenClient.chat(text)
                    : appConfig.getWeChatAutoReplyText();
            client.sendText(sender, reply);
            log.info(
                "Sent {} reply to userId={}",
                appConfig.isWeChatLlmReplyEnabled() ? "LLM" : "fixed verification",
                sender);
          }
        } catch (Exception e) {
          log.error("Failed to send verification reply to userId={}: {}", sender, e.getMessage());
        }
      }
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

    private boolean isReplyableIncomingMessage(String sender, String text) {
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
      return text != null && !text.isBlank();
    }
  }
}
