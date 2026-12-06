package com.yris.admin.chatbot.service;

import com.yris.admin.chatbot.dto.interdomain.query.ChatbotConversationPageQuery;
import com.yris.admin.chatbot.dto.interdomain.query.ChatbotTurnPageQuery;
import com.yris.admin.chatbot.exception.ChatbotException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 목록 파라미터 검사(SPEC-FDH-356-admin-api §3) — 하나라도 어기면 400 {@code invalid-query}다. {@code
 * MemberRequestValidator} 선례.
 *
 * <p>여기까지는 DB를 읽지 않는다. 빈 문자열은 «없음»과 같다 — 화면이 빈 필터 칸을 그대로 실어 보낼 수 있다.
 */
final class ChatbotQueryValidator {

  static final int DEFAULT_SIZE = 50;
  static final int MAX_SIZE = 50;

  static final Set<String> RESULTS =
      Set.of("answered", "absent", "refused_scope", "refused_budget", "aborted");

  private static final Pattern POSITIVE_LONG = Pattern.compile("^[1-9][0-9]{0,18}$");

  private static final Pattern SIZE = Pattern.compile("^[0-9]{1,3}$");

  /** UUID 전체(36자) — {@code UUID.fromString}은 일부만 온 표기도 받는다. */
  private static final Pattern CANONICAL_UUID =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  /** 대화 커서 — {@code <last_turn_at의 유닉스 마이크로초>_<대화 UUID>}. */
  private static final Pattern CONVERSATION_CURSOR =
      Pattern.compile(
          "^([0-9]{1,18})_([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})$");

  private static final long MICROS_PER_SECOND = 1_000_000L;

  private ChatbotQueryValidator() {}

  static TurnCriteria turns(ChatbotTurnPageQuery query) {
    Long animeId = positiveLong(query.animeId(), "animeId");
    UUID ownerId = ownerId(query.ownerId());
    String result = blankToNull(query.result());
    if (result != null && !RESULTS.contains(result)) {
      throw ChatbotException.invalidQuery("result");
    }
    Period period = period(query.from(), query.to());
    Long cursor = positiveLong(query.cursor(), "cursor");
    return new TurnCriteria(animeId, ownerId, result, period, cursor, size(query.size()));
  }

  static ConversationCriteria conversations(ChatbotConversationPageQuery query) {
    Long animeId = positiveLong(query.animeId(), "animeId");
    UUID ownerId = ownerId(query.ownerId());
    Period period = period(query.from(), query.to());
    ConversationCursor cursor = conversationCursor(query.cursor());
    return new ConversationCriteria(animeId, ownerId, period, cursor, size(query.size()));
  }

  /** 경로의 턴 id — 양의 정수가 아니면 그런 턴은 없다. */
  static Optional<Long> turnId(String raw) {
    return raw != null && POSITIVE_LONG.matcher(raw).matches() ? parseLong(raw) : Optional.empty();
  }

  /** 경로의 대화 id — UUID 전체가 아니면 그런 대화는 없다. */
  static Optional<UUID> conversationId(String raw) {
    return canonicalUuid(raw);
  }

  private static Optional<UUID> canonicalUuid(String raw) {
    return raw != null && CANONICAL_UUID.matcher(raw).matches()
        ? Optional.of(UUID.fromString(raw))
        : Optional.empty();
  }

  /** 대화 커서 문자열 — 마이크로초 정밀도는 {@code timestamptz}와 같아 왕복해도 값이 그대로다. */
  static String conversationCursor(Instant lastTurnAt, UUID conversationId) {
    long micros =
        Math.addExact(
            Math.multiplyExact(lastTurnAt.getEpochSecond(), MICROS_PER_SECOND),
            lastTurnAt.getNano() / 1_000);
    return micros + "_" + conversationId;
  }

  private static ConversationCursor conversationCursor(String raw) {
    String cursor = blankToNull(raw);
    if (cursor == null) {
      return null;
    }
    Matcher matcher = CONVERSATION_CURSOR.matcher(cursor);
    if (!matcher.matches()) {
      throw ChatbotException.invalidQuery("cursor");
    }
    long micros = Long.parseLong(matcher.group(1));
    Instant lastTurnAt =
        Instant.ofEpochSecond(micros / MICROS_PER_SECOND, (micros % MICROS_PER_SECOND) * 1_000);
    return new ConversationCursor(lastTurnAt, UUID.fromString(matcher.group(2)));
  }

  private static Long positiveLong(String raw, String field) {
    String value = blankToNull(raw);
    if (value == null) {
      return null;
    }
    if (!POSITIVE_LONG.matcher(value).matches()) {
      throw ChatbotException.invalidQuery(field);
    }
    return parseLong(value).orElseThrow(() -> ChatbotException.invalidQuery(field));
  }

  private static UUID ownerId(String raw) {
    String value = blankToNull(raw);
    if (value == null) {
      return null;
    }
    return canonicalUuid(value).orElseThrow(() -> ChatbotException.invalidQuery("ownerId"));
  }

  /** {@code [from, to)} — {@code from > to}면 위반, 같으면 빈 구간이다(부르는 쪽이 질의 없이 빈 목록을 낸다). */
  private static Period period(String rawFrom, String rawTo) {
    Instant from = instant(rawFrom, "from");
    Instant to = instant(rawTo, "to");
    if (from != null && to != null && from.isAfter(to)) {
      throw ChatbotException.invalidQuery("from");
    }
    return new Period(from, to);
  }

  /**
   * 시간대가 붙은 ISO-8601만 받는다 — 시간대 없는 시각은 어느 날의 몇 시인지 정해지지 않는다.
   *
   * <p>초·소수 초는 없어도 된다({@code ISO_OFFSET_DATE_TIME}) — 어드민 웹은 분 단위({@code 2026-10-19T22:01+09:00})로
   * 보낸다.
   */
  private static Instant instant(String raw, String field) {
    String value = blankToNull(raw);
    if (value == null) {
      return null;
    }
    try {
      return OffsetDateTime.parse(value).toInstant();
    } catch (DateTimeParseException exception) {
      throw ChatbotException.invalidQuery(field);
    }
  }

  private static int size(String raw) {
    String value = blankToNull(raw);
    if (value == null) {
      return DEFAULT_SIZE;
    }
    if (!SIZE.matcher(value).matches()) {
      throw ChatbotException.invalidQuery("size");
    }
    int size = Integer.parseInt(value);
    if (size < 1 || size > MAX_SIZE) {
      throw ChatbotException.invalidQuery("size");
    }
    return size;
  }

  private static Optional<Long> parseLong(String value) {
    try {
      return Optional.of(Long.parseLong(value));
    } catch (NumberFormatException exception) {
      return Optional.empty();
    }
  }

  private static String blankToNull(String raw) {
    return raw == null || raw.isBlank() ? null : raw.strip();
  }

  /** 기간. 두 끝 모두 없을 수 있다. */
  record Period(Instant from, Instant to) {

    boolean isPresent() {
      return from != null || to != null;
    }

    boolean isEmpty() {
      return from != null && to != null && !from.isBefore(to);
    }
  }

  record ConversationCursor(Instant lastTurnAt, UUID conversationId) {}

  /** 검사를 마친 턴 목록 조건. {@link #toString()}에 사용자 식별번호를 넣지 않는다. */
  record TurnCriteria(
      Long animeId, UUID ownerId, String result, Period period, Long cursor, int size) {

    @Override
    public String toString() {
      return "TurnCriteria[animeId=%s, ownerId=%s, result=%s, period=%s, cursor=%s, size=%d]"
          .formatted(animeId, ownerId == null ? "null" : "(set)", result, period, cursor, size);
    }
  }

  /** 검사를 마친 대화 목록 조건. */
  record ConversationCriteria(
      Long animeId, UUID ownerId, Period period, ConversationCursor cursor, int size) {

    @Override
    public String toString() {
      return "ConversationCriteria[animeId=%s, ownerId=%s, period=%s, cursor=%s, size=%d]"
          .formatted(animeId, ownerId == null ? "null" : "(set)", period, cursor, size);
    }
  }
}
