package com.github.wechat.ilink.bot.message;

import com.github.wechat.ilink.bot.config.AppConfig;
import com.github.wechat.ilink.bot.intent.IntentRecognizer;
import com.github.wechat.ilink.bot.intent.IntentRecognizer.Intent;
import com.github.wechat.ilink.bot.llm.QwenClient;
import com.github.wechat.ilink.bot.memory.ConversationMemoryStore;
import com.github.wechat.ilink.bot.speech.AudioConverter;
import com.github.wechat.ilink.bot.speech.QwenAsrClient;
import com.github.wechat.ilink.bot.speech.QwenTtsClient;
import com.github.wechat.ilink.bot.weather.Weather;
import com.github.wechat.ilink.sdk.ILinkClient;
import com.github.wechat.ilink.sdk.core.listener.OnMessageListener;
import com.github.wechat.ilink.sdk.core.model.MessageItem;
import com.github.wechat.ilink.sdk.core.model.WeixinMessage;
import com.github.wechat.ilink.sdk.core.model.VoiceItem;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Routes iLink messages without blocking the long-poll thread on LLM and media work. */
public final class WeChatMessageRouter implements OnMessageListener, AutoCloseable {
  private static final Logger log = LoggerFactory.getLogger(WeChatMessageRouter.class);
  private static final long ATTACHMENT_WAIT_SECONDS = 3L;
  private static final long WEATHER_LOCATION_WAIT_MILLIS = Duration.ofMinutes(2).toMillis();

  private final AtomicReference<ILinkClient> clientRef;
  private final AppConfig config;
  private final QwenClient qwenClient;
  private final QwenAsrClient asrClient;
  private final QwenTtsClient ttsClient;
  private final AudioConverter audioConverter = new AudioConverter(Path.of("runtime", "audio"));
  private final IntentRecognizer intentRecognizer = new IntentRecognizer();
  private final Weather weather;
  private final ConversationMemoryStore memory;
  private final MessageDeduplicator deduplicator =
      new MessageDeduplicator(Duration.ofMinutes(5), 2_000);
  private final PerUserTaskExecutor tasks = new PerUserTaskExecutor();
  private final ScheduledExecutorService scheduler =
      Executors.newSingleThreadScheduledExecutor(
          runnable -> Thread.ofPlatform().name("wechat-attachment-buffer").daemon(true).unstarted(runnable));
  private final ConcurrentHashMap<String, PendingImage> pendingImages = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Long> awaitingWeatherLocation = new ConcurrentHashMap<>();

  public WeChatMessageRouter(
      AtomicReference<ILinkClient> clientRef,
      AppConfig config,
      ConversationMemoryStore memory) {
    this.clientRef = clientRef;
    this.config = config;
    this.memory = memory;
    this.qwenClient = new QwenClient(config);
    this.asrClient = new QwenAsrClient(config);
    this.ttsClient = new QwenTtsClient(config);
    this.weather = new Weather(config);
  }

  @Override
  public void onMessages(List<WeixinMessage> messages) {
    for (WeixinMessage message : messages) {
      route(message);
    }
  }

  private void route(WeixinMessage message) {
    String sender = message.getFrom_user_id();
    if (!isReplyableIncomingMessage(sender) || deduplicator.isDuplicate(message.getMessage_id())) {
      return;
    }
    String text = readText(message);
    MessageItem image = findImage(message);
    MessageItem voice = findVoice(message);
    log.info(
        "Received WeChat message: messageId={}, fromUserId={}, type={}",
        message.getMessage_id(),
        sender,
        text != null ? "text" : image != null ? "image" : voice != null ? "voice" : "unsupported");

    if (image != null) {
      bufferImage(sender, image);
      return;
    }
    if (voice != null) {
      tasks.submit(sender, () -> replyToVoice(sender, voice));
      return;
    }
    if (text != null && !text.isBlank()) {
      PendingImage pending = pendingImages.remove(sender);
      if (pending != null) {
        pending.flushTask().cancel(false);
        tasks.submit(sender, () -> replyToImage(sender, pending.item(), text));
      } else {
        tasks.submit(sender, () -> replyToText(sender, text));
      }
    }
  }

  private void bufferImage(String sender, MessageItem image) {
    ScheduledFuture<?> flush =
        scheduler.schedule(
            () -> {
              PendingImage pending = pendingImages.remove(sender);
              if (pending != null) {
                tasks.submit(sender, () -> replyToImage(sender, pending.item(), null));
              }
            },
            ATTACHMENT_WAIT_SECONDS,
            TimeUnit.SECONDS);
    PendingImage previous = pendingImages.put(sender, new PendingImage(image, flush));
    if (previous != null) {
      previous.flushTask().cancel(false);
      tasks.submit(sender, () -> replyToImage(sender, previous.item(), null));
    }
    log.info("Buffered image for userId={} for up to {} seconds", sender, ATTACHMENT_WAIT_SECONDS);
  }

  private void replyToText(String sender, String text) {
    try {
      ILinkClient client = requireClient();
      IntentRecognizer.Result recognized = intentRecognizer.recognize(text);
      if (recognized.intent() == Intent.CLEAR_MEMORY) {
        memory.clear(sender);
        client.sendText(sender, "已清除当前会话的短期记忆。");
        return;
      }
      if (recognized.intent() == Intent.WEATHER) {
        if (recognized.location() == null) {
          awaitingWeatherLocation.put(
              sender, System.currentTimeMillis() + WEATHER_LOCATION_WAIT_MILLIS);
        } else {
          awaitingWeatherLocation.remove(sender);
        }
        replyToWeather(client, sender, text, recognized.location());
        return;
      }
      if (isAwaitingWeatherLocation(sender)) {
        String location = intentRecognizer.extractLocationReply(text);
        if (location != null) {
          awaitingWeatherLocation.remove(sender);
          replyToWeather(client, sender, text, location);
          return;
        }
      }
      String reply =
          config.isWeChatLlmReplyEnabled()
              ? qwenClient.chat(memory.getRecentTurns(sender), text)
              : config.getWeChatAutoReplyText();
      client.sendText(sender, reply);
      memory.addTurn(sender, text, reply);
      log.info("Sent text reply to userId={}", sender);
    } catch (Exception e) {
      log.error("Failed to process text message for userId={}: {}", sender, e.getMessage(), e);
      sendFailure(sender, "消息处理失败，请稍后重试。");
    }
  }

  private void replyToWeather(ILinkClient client, String sender, String userText, String location)
      throws Exception {
    if (location == null || location.isBlank()) {
      client.sendText(sender, "请告诉我城市，例如：北京今天天气怎么样？");
      return;
    }
    if (!config.hasWeatherProvider()) {
      client.sendText(sender, "天气功能代码已就绪，但尚未配置天气服务密钥。");
      return;
    }
    try {
      String reply = weather.current(location).toChineseText();
      client.sendText(sender, reply);
      memory.addTurn(sender, userText, reply);
      awaitingWeatherLocation.put(
          sender, System.currentTimeMillis() + WEATHER_LOCATION_WAIT_MILLIS);
      log.info("Sent current weather reply to userId={} for location={}", sender, location);
    } catch (IOException weatherError) {
      log.warn(
          "Weather lookup failed for userId={} location={}: {}",
          sender,
          location,
          weatherError.getMessage());
      client.sendText(sender, "天气查询失败：" + weatherError.getMessage());
    }
  }

  private boolean isAwaitingWeatherLocation(String sender) {
    Long expiresAt = awaitingWeatherLocation.get(sender);
    if (expiresAt == null) return false;
    if (expiresAt < System.currentTimeMillis()) {
      awaitingWeatherLocation.remove(sender, expiresAt);
      return false;
    }
    return true;
  }

  private void replyToImage(String sender, MessageItem image, String textPrompt) {
    try {
      ILinkClient client = requireClient();
      if (!config.isWeChatLlmReplyEnabled()) {
        client.sendText(sender, config.getWeChatAutoReplyText());
        return;
      }
      long downloadStartedAt = System.nanoTime();
      byte[] imageBytes = client.downloadImageFromMessageItem(image);
      String mimeType = detectImageMimeType(imageBytes);
      log.info(
          "Downloaded WeChat image: bytes={}, mimeType={}, elapsedMs={}",
          imageBytes.length,
          mimeType,
          elapsedMillis(downloadStartedAt));
      String prompt =
          textPrompt == null || textPrompt.isBlank()
              ? "请简洁描述图片内容。若图片包含清晰文字，请准确提取；若文字模糊，请明确说明。"
              : textPrompt;
      long visionStartedAt = System.nanoTime();
      String reply =
          qwenClient.chatWithImage(
              memory.getRecentTurns(sender), imageBytes, mimeType, prompt);
      client.sendText(sender, reply);
      memory.addTurn(sender, "[图片] " + prompt, reply);
      log.info("Sent vision reply to userId={}; modelElapsedMs={}", sender, elapsedMillis(visionStartedAt));
    } catch (Exception e) {
      log.error("Failed to process image for userId={}: {}", sender, e.getMessage(), e);
      sendFailure(sender, "图片处理失败，请稍后重试或换一张较小的 JPG/PNG 图片。");
    }
  }

  private void replyToVoice(String sender, MessageItem voiceMessage) {
    try {
      ILinkClient client = requireClient();
      VoiceItem voice = voiceMessage.getVoice_item();
      String transcript = voice.getText();
      String transcriptSource = "WeChat";
      if (transcript == null || transcript.isBlank()) {
        String mimeType = voiceMimeType(voice.getEncode_type());
        if (mimeType == null) {
          client.sendText(
              sender,
              "已收到语音，但当前消息没有微信转写，且音频为 Silk 格式。请稍后重试或暂时发送文字。");
          log.warn("Voice has no transcript and unsupported encodeType={}", voice.getEncode_type());
          return;
        }
        byte[] audio = client.downloadVoiceFromMessageItem(voiceMessage);
        transcript = asrClient.transcribe(audio, mimeType);
        transcriptSource = config.getQwenAsrModel();
      }
      transcript = transcript.trim();
      log.info("Recognized voice for userId={} via {}: chars={}", sender, transcriptSource, transcript.length());

      String reply =
          config.isWeChatLlmReplyEnabled()
              ? qwenClient.chat(memory.getRecentTurns(sender), transcript)
              : config.getWeChatAutoReplyText();
      client.sendText(sender, "语音识别：" + transcript + "\n\n" + reply);
      memory.addTurn(sender, "[语音] " + transcript, reply);

      QwenTtsClient.Audio generated = ttsClient.synthesize(textForSpeech(reply));
      byte[] mp3 = audioConverter.toMp3(generated);
      client.sendFile(sender, mp3, "语音回复.mp3", null);
      log.info("Sent TTS MP3 reply to userId={}; bytes={}", sender, mp3.length);
    } catch (Exception e) {
      log.error("Failed to process voice for userId={}: {}", sender, e.getMessage(), e);
      sendFailure(sender, "语音处理失败，请稍后重试或暂时发送文字。");
    }
  }

  private void sendFailure(String sender, String message) {
    try {
      ILinkClient client = clientRef.get();
      if (client != null && client.getLoginContext() != null) {
        client.sendText(sender, message);
      }
    } catch (Exception sendError) {
      log.error("Failed to send error notice to userId={}: {}", sender, sendError.getMessage());
    }
  }

  private ILinkClient requireClient() {
    ILinkClient client = clientRef.get();
    if (client == null || client.getLoginContext() == null) {
      throw new IllegalStateException("WeChat client is not logged in");
    }
    return client;
  }

  private boolean isReplyableIncomingMessage(String sender) {
    if (!config.isWeChatAutoReplyEnabled() || sender == null || sender.isBlank()) {
      return false;
    }
    ILinkClient client = clientRef.get();
    if (client == null || client.getLoginContext() == null) {
      return false;
    }
    return !sender.equals(client.getLoginContext().getBotId());
  }

  static String readText(WeixinMessage message) {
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

  private static MessageItem findVoice(WeixinMessage message) {
    if (message.getItem_list() == null) {
      return null;
    }
    for (MessageItem item : message.getItem_list()) {
      if (item.getVoice_item() != null) {
        return item;
      }
    }
    return null;
  }

  private static String voiceMimeType(Integer encodeType) {
    if (encodeType == null) return null;
    return switch (encodeType) {
      case 5 -> "audio/amr";
      case 7 -> "audio/mpeg";
      case 8 -> "audio/ogg";
      default -> null;
    };
  }

  private static String textForSpeech(String reply) {
    String plain = reply.replaceAll("[`*_#>]", "").replaceAll("\\s+", " ").trim();
    return plain.length() <= 500 ? plain : plain.substring(0, 500);
  }

  static String detectImageMimeType(byte[] bytes) {
    if (startsWith(bytes, 0x89, 0x50, 0x4E, 0x47)) return "image/png";
    if (startsWith(bytes, 0xFF, 0xD8, 0xFF)) return "image/jpeg";
    if (startsWith(bytes, 'G', 'I', 'F', '8')) return "image/gif";
    if (bytes.length >= 12
        && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
        && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
      return "image/webp";
    }
    log.warn("Unknown image format; submitting it as JPEG to the vision model");
    return "image/jpeg";
  }

  private static boolean startsWith(byte[] bytes, int... prefix) {
    if (bytes.length < prefix.length) return false;
    for (int index = 0; index < prefix.length; index++) {
      if ((bytes[index] & 0xFF) != prefix[index]) return false;
    }
    return true;
  }

  private static long elapsedMillis(long startedAt) {
    return (System.nanoTime() - startedAt) / 1_000_000L;
  }

  @Override
  public void close() {
    for (PendingImage pending : pendingImages.values()) {
      pending.flushTask().cancel(false);
    }
    awaitingWeatherLocation.clear();
    scheduler.close();
    tasks.close();
  }

  private record PendingImage(MessageItem item, ScheduledFuture<?> flushTask) {}
}
