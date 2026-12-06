package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.event.TierEventBus;
import com.yris.cowatch.common.exception.VisitorIdRequiredException;
import com.yris.cowatch.common.id.UuidV7;
import com.yris.cowatch.common.realtime.TierSessions;
import com.yris.cowatch.common.realtime.TierSessions.TierSession;
import com.yris.cowatch.common.web.StompErrors;
import com.yris.cowatch.tierlist.dto.interdomain.command.ReportTierChatCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.TierChatCommand;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardRow;
import com.yris.cowatch.tierlist.repository.TierChatRepository;
import com.yris.cowatch.tierlist.repository.TierChatRepository.ReportRow;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.RateBucket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 티어표 실시간 채팅과 그 신고.
 *
 * <p>지난 대화는 보여 주지 않는다 — 메시지는 토픽으로 흘려보내고, 신고할 때 원문을 맞춰 보려고 Redis에 잠깐만 둔다. 신고는 그 원문을 신고 행에
 * 복사한다(클라이언트가 보낸 글을 믿지 않는다). 차단은 브라우저가 이벤트의 {@code sender}로 혼자 하므로 서버는 모른다.
 *
 * <p>거절은 보낸 세션의 오류 큐에 {@code {"type","itemId":null}}로 알린다 — 슬러그가 {@code chat-}으로 시작해 이동 거절과 갈린다.
 * 신고는 댓글 신고처럼 형식이 맞으면 결과와 관계없이 같은 응답이고, 처리 구분은 INFO 로그 {@code tier.chat.report}에만 남긴다.
 */
@Slf4j
@Service
public class TierChatService {

  static final String LOG_EVENT = "tier.chat.report";
  static final int TEXT_MAX = 200;
  static final int REASON_TEXT_MAX = 200;
  static final int NONCE_MAX = 40;

  /** {@code sender} 길이(16진수). 다른 사람과 겹칠 일이 없을 만큼이면 된다. */
  private static final int SENDER_LENGTH = 16;

  private final TierSessions sessions;
  private final TierRedisRepository redis;
  private final TierBoardService boardService;
  private final TierBoardRepository boards;
  private final TierChatRepository chats;
  private final TierRateLimiter rateLimiter;
  private final TierEventBus events;
  private final StompErrors stompErrors;
  private final TierProperties properties;
  private final JsonMapper jsonMapper;
  private final Clock clock;

  public TierChatService(
      TierSessions sessions,
      TierRedisRepository redis,
      TierBoardService boardService,
      TierBoardRepository boards,
      TierChatRepository chats,
      TierRateLimiter rateLimiter,
      TierEventBus events,
      StompErrors stompErrors,
      TierProperties properties,
      JsonMapper jsonMapper,
      Clock clock) {
    this.sessions = sessions;
    this.redis = redis;
    this.boardService = boardService;
    this.boards = boards;
    this.chats = chats;
    this.rateLimiter = rateLimiter;
    this.events = events;
    this.stompErrors = stompErrors;
    this.properties = properties;
    this.jsonMapper = jsonMapper;
    this.clock = clock;
  }

  /** 거절 본문 — 이동 거절과 같은 모양이다. */
  record Rejection(String type, Long itemId) {}

  /**
   * Redis에 잠깐 두는 메시지.
   *
   * @param boardId 티어표 ID
   * @param visitorId 보낸 사람의 방문자 번호
   * @param name 표시 이름 — 없으면 null
   * @param text 글
   * @param sentAt 보낸 시각
   */
  record Stored(String boardId, UUID visitorId, String name, String text, Instant sentAt) {}

  /** 채팅 한 줄 — 받아들이면 {@code chat} 이벤트를 내고, 아니면 보낸 세션에 거절을 알린다. */
  public void send(TierChatCommand command) {
    TierSession session = sessions.session(command.sessionId()).orElse(null);
    if (session == null) {
      return;
    }
    try {
      String rejected = deliver(command, session);
      if (rejected != null) {
        reject(session.sessionId(), rejected);
      }
    } catch (RuntimeException e) {
      log.warn("tier chat failed boardId={} cause={}", command.boardId(), e.toString());
      reject(session.sessionId(), "chat-failed");
    }
  }

  /** 본문을 JSON으로 읽지 못한 채팅. */
  public void rejectUnreadable(String sessionId) {
    if (sessions.session(sessionId).isPresent()) {
      reject(sessionId, "chat-invalid");
    }
  }

  /**
   * @return 거절 슬러그 — 보냈으면 null
   */
  private String deliver(TierChatCommand command, TierSession session) {
    String text = text(command.body());
    if (text == null) {
      return "chat-invalid";
    }
    TierProperties.Rates rates = rateLimiter.rates();
    try {
      rateLimiter.consume(
          TierRateLimiter.bucket(rates.chatVisitor(), "chat", "v", session.visitorId()),
          TierRateLimiter.bucket(
              rates.chatIp(),
              "chat",
              "ip",
              session.clientIp() == null ? "unknown" : session.clientIp()));
    } catch (TierException e) {
      return "chat-rate-limited";
    }
    if (!redis.isLoaded(command.boardId()) && !boardService.load(command.boardId())) {
      return "chat-board-not-found";
    }
    Instant now = clock.instant();
    String messageId = UuidV7.next(now).toString();
    redis.saveChatMessage(
        messageId,
        jsonMapper.writeValueAsString(
            new Stored(command.boardId(), session.visitorId(), session.displayName(), text, now)),
        properties.chat().retention());
    events.publish(
        command.boardId(),
        TierEvents.Chat.of(
            messageId,
            sender(session.visitorId()),
            session.displayName(),
            text,
            nonce(command.body())));
    return null;
  }

  /**
   * @return 앞뒤 공백을 지운 1~{@link #TEXT_MAX}자 글 — 아니면 null
   */
  private static String text(JsonNode body) {
    if (body == null || !body.isObject()) {
      return null;
    }
    JsonNode node = body.get("text");
    if (node == null || !node.isString()) {
      return null;
    }
    String value = node.asString().strip();
    return value.isEmpty() || TierInputs.codePoints(value) > TEXT_MAX ? null : value;
  }

  private static String nonce(JsonNode body) {
    JsonNode node = body.get("nonce");
    return node != null && node.isString() && node.asString().length() <= NONCE_MAX
        ? node.asString()
        : null;
  }

  /** 방문자 번호는 추측할 수 없는 UUID라 해시만으로 되돌릴 수 없다 — 비밀값을 따로 두지 않는다. */
  static String sender(UUID visitorId) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(("tier-chat:" + visitorId).getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(hash).substring(0, SENDER_LENGTH);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * @throws VisitorIdRequiredException 회원 토큰도 방문자 번호도 없으면
   */
  public void report(ReportTierChatCommand command) {
    String reasonText =
        "OTHER".equals(command.reason())
            ? TierInputs.requireText(command.reasonText(), REASON_TEXT_MAX, "reasonText")
            : null;
    boolean member = command.memberId() != null;
    if (!member && command.visitorId() == null) {
      throw new VisitorIdRequiredException();
    }
    String reporter = member ? "member:" + command.memberId() : "visitor:" + command.visitorId();
    String outcome = outcome(command, reporter, reasonText);
    log.atInfo()
        .addKeyValue("event", LOG_EVENT)
        .addKeyValue("outcome", outcome)
        .addKeyValue("reporter", member ? "member" : "visitor")
        .log("tier chat report");
  }

  private String outcome(ReportTierChatCommand command, String reporter, String reasonText) {
    UUID messageId = messageId(command.messageId());
    String json = messageId == null ? null : redis.chatMessage(messageId.toString());
    if (json == null) {
      return "not-found";
    }
    Stored stored = jsonMapper.readValue(json, Stored.class);
    if (!stored.boardId().equals(command.boardId())) {
      return "not-found";
    }
    BoardRow board = boards.findByUid(stored.boardId()).orElse(null);
    if (board == null) {
      return "not-found";
    }
    if (stored.visitorId().equals(command.visitorId())) {
      return "own";
    }
    if (chats.reportExists(messageId, reporter)) {
      return "duplicate";
    }
    RateBucket bucket =
        command.memberId() != null
            ? TierRateLimiter.bucket(
                rateLimiter.rates().report(), "report", "m", command.memberId())
            : TierRateLimiter.bucket(
                rateLimiter.rates().report(), "report", "v", command.visitorId());
    try {
      rateLimiter.consume(bucket);
    } catch (TierException e) {
      return "rate-limited";
    }
    int inserted =
        chats.insertReport(
            new ReportRow(
                board.id(),
                messageId,
                "visitor:" + stored.visitorId(),
                stored.name(),
                stored.text(),
                stored.sentAt(),
                reporter,
                command.reason(),
                reasonText));
    return inserted == 1 ? "accepted" : "duplicate";
  }

  /**
   * @return UUID 모양이면 그 값 — 아니면 null(없는 메시지와 같다)
   */
  private static UUID messageId(String value) {
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private void reject(String sessionId, String slug) {
    stompErrors.sendBody(sessionId, new Rejection(slug, null));
  }
}
