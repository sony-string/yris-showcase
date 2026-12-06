package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.event.TierEventBus;
import com.yris.cowatch.common.realtime.TierSessions;
import com.yris.cowatch.common.realtime.TierSessions.TierSession;
import com.yris.cowatch.common.web.StompErrors;
import com.yris.cowatch.tierlist.dto.interdomain.command.TierDragCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.TierMoveCommand;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.MoveArgs;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.MoveOutcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 이동·드래그 표시.
 *
 * <p>이동은 형식·작품 풀을 이 서버에서 보고, 순서·잠금·레이트리밋·보관 작품·같은 키는 이동 스크립트 하나가 본다. 거절은 보낸 세션의 오류 큐에 {@code
 * {"type", "itemId"}}로만 알린다(클라이언트는 그 작품을 서버 확인 상태로 되돌린다). 드래그 표시는 저장하지 않고 그대로 낸다.
 */
@Slf4j
@Service
public class TierMoveService {

  /** 정렬 키가 이 글자 수 이상이면 {@code sort-key-too-long}이다. 꼬리 4글자를 붙여도 저장 칸(64자)에 든다. */
  static final int SORT_KEY_TOO_LONG = 61;

  /** 꼬리 길이. */
  static final int SUFFIX_LENGTH = 4;

  /** 같은 줄 같은 키가 꼬리를 붙여도 겹칠 때 새 꼬리로 다시 실행하는 횟수. */
  static final int COLLISION_ATTEMPTS = 3;

  private static final Pattern SORT_KEY = Pattern.compile("[A-Za-z][0-9A-Za-z]{0,59}");
  private static final Set<String> TIERS = Set.of("S", "A", "B", "C", "D", "U");
  private static final String DIGITS =
      "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

  private final TierSessions sessions;
  private final TierRedisRepository redis;
  private final TierPoolCache poolCache;
  private final TierBoardService boardService;
  private final TierRateLimiter rateLimiter;
  private final TierEventBus events;
  private final StompErrors stompErrors;

  public TierMoveService(
      TierSessions sessions,
      TierRedisRepository redis,
      TierPoolCache poolCache,
      TierBoardService boardService,
      TierRateLimiter rateLimiter,
      TierEventBus events,
      StompErrors stompErrors) {
    this.sessions = sessions;
    this.redis = redis;
    this.poolCache = poolCache;
    this.boardService = boardService;
    this.rateLimiter = rateLimiter;
    this.events = events;
    this.stompErrors = stompErrors;
  }

  /** 거절 본문. */
  record Rejection(String type, Long itemId) {}

  /** 이동 한 건 — 받아들이면 {@code move} 이벤트를 내고, 아니면 보낸 세션에 거절을 알린다. */
  public void move(TierMoveCommand command) {
    TierSession session = sessions.session(command.sessionId()).orElse(null);
    if (session == null) {
      return;
    }
    JsonNode body = command.body();
    Long itemId = itemId(body);
    try {
      String rejected = validate(body, itemId);
      if (rejected == null) {
        rejected = apply(command.boardId(), session, itemId, body);
      }
      if (rejected != null) {
        reject(session.sessionId(), rejected, itemId);
      }
    } catch (RuntimeException e) {
      log.warn(
          "tier move failed boardId={} itemId={} cause={}",
          command.boardId(),
          itemId,
          e.toString());
      reject(session.sessionId(), "internal-error", itemId);
    }
  }

  /** 본문을 JSON으로 읽지 못한 이동 — {@code invalid-request}({@code itemId: null}). */
  public void rejectUnreadable(String sessionId) {
    if (sessions.session(sessionId).isPresent()) {
      reject(sessionId, "invalid-request", null);
    }
  }

  /**
   * 드래그 표시 — {@code itemId}가 1 이상 정수나 null이 아니면 알리지 않고 버린다. 연결마다 정한 빈도를 넘은 프레임({@link
   * TierSessions#takeDragFrame})도 같이 버린다. 보낸 세션도 자기 표시를 받는다.
   */
  public void drag(TierDragCommand command) {
    TierSession session = sessions.session(command.sessionId()).orElse(null);
    JsonNode body = command.body();
    if (session == null || body == null || !body.isObject() || !body.has("itemId")) {
      return;
    }
    JsonNode item = body.get("itemId");
    Long itemId = null;
    if (!item.isNull()) {
      itemId = itemId(body);
      if (itemId == null) {
        return;
      }
    }
    if (!sessions.takeDragFrame(command.sessionId())) {
      return;
    }
    events.publish(
        command.boardId(), TierEvents.Drag.of(itemId, session.displayName(), session.sid()));
  }

  /**
   * @return 1 이상 정수 {@code itemId} — 아니면 null
   */
  private static Long itemId(JsonNode body) {
    if (body == null || !body.isObject()) {
      return null;
    }
    JsonNode item = body.get("itemId");
    if (item == null || !item.isIntegralNumber() || !item.canConvertToLong()) {
      return null;
    }
    long value = item.asLong();
    return value >= 1 ? value : null;
  }

  /**
   * @return 거절 슬러그 — 형식이 맞으면 null
   */
  private static String validate(JsonNode body, Long itemId) {
    if (itemId == null) {
      return "invalid-request";
    }
    String tier = text(body.get("tier"));
    if (tier == null || !TIERS.contains(tier)) {
      return "invalid-request";
    }
    if ("U".equals(tier)) {
      return null;
    }
    String key = text(body.get("key"));
    if (key == null) {
      return "invalid-request";
    }
    if (key.length() >= SORT_KEY_TOO_LONG) {
      return "sort-key-too-long";
    }
    return SORT_KEY.matcher(key).matches() ? null : "invalid-request";
  }

  private static String text(JsonNode node) {
    return node != null && node.isString() ? node.asString() : null;
  }

  /**
   * 이동 스크립트를 돌린다 — 올라 있지 않으면 한 번 올리고, 같은 키가 꼬리를 붙여도 겹치면 새 꼬리로 다시 돈다.
   *
   * @return 거절 슬러그 — 받아들였으면 null
   */
  private String apply(String boardId, TierSession session, long itemId, JsonNode body) {
    TierPoolCache.Item item = poolCache.pool().find(itemId);
    if (item == null) {
      return "item-not-found";
    }
    String tier = body.get("tier").asString();
    String key = "U".equals(tier) ? "" : body.get("key").asString();
    TierProperties.Rates rates = rateLimiter.rates();
    boolean loaded = false;
    for (int attempt = 0; attempt < COLLISION_ATTEMPTS; ) {
      MoveOutcome outcome =
          redis.move(
              new MoveArgs(
                  boardId,
                  itemId,
                  tier,
                  key,
                  suffixes(),
                  item.archived(),
                  TierRateLimiter.bucket(rates.moveVisitor(), "move", "v", session.visitorId()),
                  TierRateLimiter.bucket(
                      rates.moveIp(),
                      "move",
                      "ip",
                      session.clientIp() == null ? "unknown" : session.clientIp())));
      switch (outcome.code()) {
        case "ok" -> {
          events.publish(
              boardId,
              TierEvents.Move.of(
                  itemId,
                  tier,
                  "U".equals(tier) ? null : outcome.key(),
                  outcome.seq(),
                  outcome.epoch(),
                  session.displayName()));
          return null;
        }
        case "not-loaded" -> {
          if (loaded || !boardService.load(boardId)) {
            return "board-not-found";
          }
          loaded = true;
        }
        case "collision" -> attempt++;
        case "board-locked", "rate-limited", "item-not-found" -> {
          return outcome.code();
        }
        default -> throw new IllegalStateException("unknown tier move outcome " + outcome.code());
      }
    }
    throw new IllegalStateException("tier sort key collided after retries");
  }

  /**
   * @return 꼬리 후보 셋 — {@code [0-9A-Za-z]} 4글자, 마지막 글자는 {@code 0}이 아니다
   */
  static List<String> suffixes() {
    ThreadLocalRandom random = ThreadLocalRandom.current();
    List<String> suffixes = new ArrayList<>(COLLISION_ATTEMPTS);
    for (int i = 0; i < COLLISION_ATTEMPTS; i++) {
      char[] chars = new char[SUFFIX_LENGTH];
      for (int c = 0; c < SUFFIX_LENGTH - 1; c++) {
        chars[c] = DIGITS.charAt(random.nextInt(DIGITS.length()));
      }
      chars[SUFFIX_LENGTH - 1] = DIGITS.charAt(1 + random.nextInt(DIGITS.length() - 1));
      suffixes.add(new String(chars));
    }
    return suffixes;
  }

  private void reject(String sessionId, String slug, Long itemId) {
    stompErrors.sendBody(sessionId, new Rejection(slug, itemId));
  }
}
