package com.yris.admin.crossdb.chatbot.repository;

import com.yris.admin.chatbot.exception.ChatbotException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code yris_chatbot}의 턴·대화 읽기(SPEC-FDH-356-admin-api §3·§5). 스키마 소유자는 yris-chatbot-api다 — 엔티티 없이
 * SQL만 둔다.
 *
 * <p><strong>질의마다 어느 인덱스를 타는지가 계약이다</strong>(ARCH-FDH-356 §4). 턴 목록은 {@code id} 하나로 정렬·커서·기간이
 * 모이고(§6 D-3), 필터마다 그 필터의 {@code (…, id DESC)} 인덱스를 거꾸로 훑다 {@code LIMIT}에서 멈춘다. 대화 목록은 {@code
 * (last_turn_at, id)}다. 이 모양을 {@code ChatbotIndexShapeIT}가 {@code EXPLAIN}으로 지킨다.
 *
 * <p><strong>챗봇 DB 실패는 여기서 503 {@code chatbot-unavailable}로 바뀐다</strong> — 연결 실패·3초 초과·SQL 오류(스키마
 * 어긋남 포함) 모두다. 변환을 이 클래스에 두는 것은 같은 요청의 {@code yris_core} 실패(작품 제목)가 이 슬러그로 섞이지 않게 하기 위해서다. 트랜잭션은 열지
 * 않는다 — 질의 하나씩이 각자 완결이다.
 */
@Repository
public class ChatbotHistoryRepository {

  private static final Logger LOG = LoggerFactory.getLogger(ChatbotHistoryRepository.class);

  /** 목록 한 줄의 칸. 아직 답을 만드는 턴({@code streaming})은 결과가 «진행 중»이다(ARCH-FDH-356 §4 상태 전이). */
  private static final String TURN_COLUMNS =
      """
      t.id, t.created_at, t.anime_id, t.episode_cut_answer, t.question,
      CASE WHEN t.status = 'streaming' THEN NULL ELSE t.result END AS result,
      t.user_uid, t.visitor_id, t.conversation_id,
      (t.prompt_tokens::bigint + t.completion_tokens + t.reasoning_tokens + t.embedding_tokens)
          AS total_tokens
      """;

  /**
   * 턴 비용(마이크로달러) — SPEC-FDH-12-chatbot-quota §3.3의 식을 챗봇 {@code pricing.py}의 {@code COST}와 같은 SQL로
   * 옮긴 것이다(사용자 택일: 어드민에 복제). 별칭 t = 턴, a = 답변 단가 행, e = 임베딩 단가 행. 단가 행이 없는 몫은 0이고 결과는 내림이다.
   *
   * <p>⚠ 챗봇 쪽 식이 바뀌면 여기도 바꿔야 한다 — 같은 값을 두 레포가 따로 계산한다.
   */
  private static final String COST =
      """
      floor((
          COALESCE(
              (t.prompt_tokens - t.cached_tokens)::numeric * a.input_usd_micro_per_1m
              + t.cached_tokens::numeric
                  * COALESCE(a.cached_input_usd_micro_per_1m, a.input_usd_micro_per_1m)
              + (t.completion_tokens::numeric + t.reasoning_tokens) * a.output_usd_micro_per_1m,
              0
          ) + COALESCE(t.embedding_tokens::numeric * e.embedding_usd_micro_per_1m, 0)
      ) / 1000000)::bigint
      """;

  private static final String DETAIL_SQL =
      """
      SELECT %s,
             t.answer, t.evidence::text AS evidence, t.episode_cut_basis,
             t.prompt_tokens, t.cached_tokens, t.completion_tokens, t.reasoning_tokens,
             t.embedding_tokens, %s AS cost_usd_micro,
             t.first_sentence_ms, t.duration_ms, t.trace_id, t.model, t.prompt_version
        FROM turn t
        LEFT JOIN model_price a ON a.id = t.model_price_id
        LEFT JOIN model_price e ON e.id = t.embedding_model_price_id
      """
          .formatted(TURN_COLUMNS, COST);

  /** 대화 한 줄의 칸. 턴 수와 마지막 질문은 {@code (conversation_id, id DESC)} 인덱스 부분 질의로 붙인다(SPEC §5). */
  private static final String CONVERSATION_COLUMNS =
      """
      c.id, c.title, c.anime_id, c.created_at, c.last_turn_at, c.user_uid, c.visitor_id,
      (SELECT count(*) FROM turn t WHERE t.conversation_id = c.id) AS turn_count,
      (SELECT t.question FROM turn t WHERE t.conversation_id = c.id
        ORDER BY t.id DESC LIMIT 1) AS last_question
      """;

  private final JdbcClient chatbotJdbcClient;

  public ChatbotHistoryRepository(@Qualifier("chatbotJdbcClient") JdbcClient chatbotJdbcClient) {
    this.chatbotJdbcClient = chatbotJdbcClient;
  }

  // ─────────────────────────── 턴 ───────────────────────────

  /** {@code created_at >= from}인 첫 턴 id — {@code (created_at, id)} 인덱스 한 칸(ARCH §6 D-3). */
  public OptionalLong firstIdFrom(Instant from) {
    return read(
        () ->
            optionalLong(
                chatbotJdbcClient
                    .sql(
                        "SELECT id FROM turn WHERE created_at >= :from"
                            + " ORDER BY created_at, id LIMIT 1")
                    .param("from", timestamp(from))
                    .query(Long.class)
                    .optional()));
  }

  /** {@code created_at < to}인 마지막 턴 id. */
  public OptionalLong lastIdBefore(Instant to) {
    return read(
        () ->
            optionalLong(
                chatbotJdbcClient
                    .sql(
                        "SELECT id FROM turn WHERE created_at < :to"
                            + " ORDER BY created_at DESC, id DESC LIMIT 1")
                    .param("to", timestamp(to))
                    .query(Long.class)
                    .optional()));
  }

  /** 턴 목록 한 묶음 — {@code id} 내림차순 {@code filter.limit()}개. */
  public List<TurnRow> findTurns(TurnFilter filter) {
    Statement statement = turnListStatement(filter);
    return read(
        () ->
            chatbotJdbcClient
                .sql(statement.sql())
                .params(statement.params())
                .query((rs, rowNum) -> turnRow(rs))
                .list());
  }

  public Optional<TurnDetailRow> findTurn(long turnId) {
    return read(
        () ->
            chatbotJdbcClient
                .sql(DETAIL_SQL + " WHERE t.id = :turnId")
                .param("turnId", turnId)
                .query((rs, rowNum) -> turnDetailRow(rs))
                .optional());
  }

  /** 대화의 턴 전부, {@code id} 오름차순. 상한이 없다 — 대화당 턴은 질문 예산이 묶어 둔다(SPEC §8). */
  public List<TurnDetailRow> findConversationTurns(UUID conversationId) {
    return read(
        () ->
            chatbotJdbcClient
                .sql(DETAIL_SQL + " WHERE t.conversation_id = :conversationId ORDER BY t.id")
                .param("conversationId", conversationId)
                .query((rs, rowNum) -> turnDetailRow(rs))
                .list());
  }

  /**
   * 턴 목록 SQL. 사용자 필터는 {@code OR}가 아니라 {@code UNION ALL} 두 갈래다 — {@code user_uid = ? OR visitor_id =
   * ?}면 두 인덱스를 합친 뒤 다시 정렬해야 하지만, 갈래마다 {@code (…, id DESC)} 인덱스를 타면 이미 정렬된 두 흐름을 합치기만 한다(Merge
   * Append). 한 턴의 소유자는 둘 중 하나뿐이라(CHECK {@code turn_owner_ck}) 겹치는 행이 없다.
   *
   * <p>⚠ 갈래에 {@code WHERE}를 쓰지 않고 소유자 칸을 {@code owner_id}로 내보내 바깥에서 거른다. 갈래에 조건이 붙으면 PostgreSQL이 그
   * 갈래를 표 훑기로 끌어올리지 못해 정렬 순서가 바깥으로 전해지지 않고, 결국 다시 정렬한다. 바깥 조건은 갈래마다 그 칸의 조건으로 내려간다.
   */
  static Statement turnListStatement(TurnFilter filter) {
    Map<String, Object> params = new LinkedHashMap<>();
    String source = "turn";
    if (filter.ownerId() != null) {
      source =
          """
          (SELECT turn.*, turn.user_uid AS owner_id FROM turn
           UNION ALL
           SELECT turn.*, turn.visitor_id AS owner_id FROM turn)""";
      params.put("ownerId", filter.ownerId());
    }
    StringBuilder where = new StringBuilder(" WHERE true");
    if (filter.ownerId() != null) {
      where.append(" AND t.owner_id = :ownerId");
    }
    if (filter.cursor() != null) {
      where.append(" AND t.id < :cursor");
      params.put("cursor", filter.cursor());
    }
    if (filter.fromId() != null) {
      where.append(" AND t.id BETWEEN :fromId AND :toId");
      params.put("fromId", filter.fromId());
      params.put("toId", filter.toId());
    }
    if (filter.animeId() != null) {
      where.append(" AND t.anime_id = :animeId");
      params.put("animeId", filter.animeId());
    }
    if (filter.result() != null) {
      where.append(" AND t.result = :result");
      params.put("result", filter.result());
    }
    params.put("limit", filter.limit());
    return new Statement(
        "SELECT "
            + TURN_COLUMNS
            + " FROM "
            + source
            + " t"
            + where
            + " ORDER BY t.id DESC LIMIT :limit",
        params);
  }

  // ─────────────────────────── 대화 ───────────────────────────

  /** 대화 목록 한 묶음 — {@code (last_turn_at, id)} 내림차순 {@code filter.limit()}개. */
  public List<ConversationRow> findConversations(ConversationFilter filter) {
    Statement statement = conversationListStatement(filter);
    return read(
        () ->
            chatbotJdbcClient
                .sql(statement.sql())
                .params(statement.params())
                .query((rs, rowNum) -> conversationRow(rs))
                .list());
  }

  public Optional<ConversationRow> findConversation(UUID conversationId) {
    return read(
        () ->
            chatbotJdbcClient
                .sql("SELECT " + CONVERSATION_COLUMNS + " FROM conversation c WHERE c.id = :id")
                .param("id", conversationId)
                .query((rs, rowNum) -> conversationRow(rs))
                .optional());
  }

  /**
   * 대화 목록 SQL. 기간은 «대화가 이어진 시간과 겹침»이다 — {@code created_at < to AND last_turn_at >= from}(PRD
   * US-3-3).
   */
  static Statement conversationListStatement(ConversationFilter filter) {
    Map<String, Object> params = new LinkedHashMap<>();
    StringBuilder where = new StringBuilder(" WHERE true");
    if (filter.cursorLastTurnAt() != null) {
      where.append(" AND (c.last_turn_at, c.id) < (:cursorLastTurnAt, :cursorId)");
      params.put("cursorLastTurnAt", timestamp(filter.cursorLastTurnAt()));
      params.put("cursorId", filter.cursorId());
    }
    if (filter.animeId() != null) {
      where.append(" AND c.anime_id = :animeId");
      params.put("animeId", filter.animeId());
    }
    if (filter.ownerId() != null) {
      where.append(" AND (c.user_uid = :ownerId OR c.visitor_id = :ownerId)");
      params.put("ownerId", filter.ownerId());
    }
    if (filter.to() != null) {
      where.append(" AND c.created_at < :to");
      params.put("to", timestamp(filter.to()));
    }
    if (filter.from() != null) {
      where.append(" AND c.last_turn_at >= :from");
      params.put("from", timestamp(filter.from()));
    }
    params.put("limit", filter.limit());
    return new Statement(
        "SELECT "
            + CONVERSATION_COLUMNS
            + " FROM conversation c"
            + where
            + " ORDER BY c.last_turn_at DESC, c.id DESC LIMIT :limit",
        params);
  }

  // ─────────────────────────── 공통 ───────────────────────────

  private static <T> T read(Supplier<T> query) {
    try {
      return query.get();
    } catch (DataAccessException exception) {
      // 원 메시지는 남기지 않는다 — PostgreSQL 오류 문구가 바인딩 값(사용자 식별번호)을 담을 수 있다.
      LOG.warn("챗봇 DB 실패 → 503. exception={}", exception.getClass().getName());
      throw ChatbotException.unavailable(exception.getClass().getSimpleName());
    }
  }

  private static OptionalLong optionalLong(Optional<Long> value) {
    return value.map(OptionalLong::of).orElseGet(OptionalLong::empty);
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    return rs.getObject(column, OffsetDateTime.class).toInstant();
  }

  private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
    int value = rs.getInt(column);
    return rs.wasNull() ? null : value;
  }

  private static TurnRow turnRow(ResultSet rs) throws SQLException {
    return new TurnRow(
        rs.getLong("id"),
        instant(rs, "created_at"),
        rs.getLong("anime_id"),
        rs.getInt("episode_cut_answer"),
        rs.getString("question"),
        rs.getString("result"),
        rs.getObject("user_uid", UUID.class),
        rs.getObject("visitor_id", UUID.class),
        rs.getObject("conversation_id", UUID.class),
        rs.getLong("total_tokens"));
  }

  private static TurnDetailRow turnDetailRow(ResultSet rs) throws SQLException {
    return new TurnDetailRow(
        turnRow(rs),
        rs.getString("answer"),
        rs.getString("evidence"),
        rs.getString("episode_cut_basis"),
        rs.getInt("prompt_tokens"),
        rs.getInt("cached_tokens"),
        rs.getInt("completion_tokens"),
        rs.getInt("reasoning_tokens"),
        rs.getInt("embedding_tokens"),
        rs.getLong("cost_usd_micro"),
        nullableInt(rs, "first_sentence_ms"),
        nullableInt(rs, "duration_ms"),
        rs.getString("trace_id"),
        rs.getString("model"),
        rs.getString("prompt_version"));
  }

  private static ConversationRow conversationRow(ResultSet rs) throws SQLException {
    return new ConversationRow(
        rs.getObject("id", UUID.class),
        rs.getString("title"),
        rs.getLong("anime_id"),
        instant(rs, "created_at"),
        instant(rs, "last_turn_at"),
        rs.getObject("user_uid", UUID.class),
        rs.getObject("visitor_id", UUID.class),
        rs.getLong("turn_count"),
        rs.getString("last_question"));
  }

  /** SQL과 이름 붙은 파라미터 — 인덱스 모양 검사가 같은 문을 {@code EXPLAIN}한다. */
  record Statement(String sql, Map<String, Object> params) {}

  /**
   * 턴 목록 조건. 비어 있는 칸은 거르지 않는다.
   *
   * @param fromId 기간을 바꾼 id 범위의 아래 끝. 있으면 {@code toId}도 있다
   * @param cursor 이 id보다 작은 턴부터
   */
  public record TurnFilter(
      Long animeId, UUID ownerId, String result, Long fromId, Long toId, Long cursor, int limit) {}

  /**
   * 대화 목록 조건. 비어 있는 칸은 거르지 않는다.
   *
   * @param cursorLastTurnAt 커서의 마지막 턴 시각. 있으면 {@code cursorId}도 있다
   */
  public record ConversationFilter(
      Long animeId,
      UUID ownerId,
      Instant from,
      Instant to,
      Instant cursorLastTurnAt,
      UUID cursorId,
      int limit) {}

  /**
   * 턴 한 줄.
   *
   * @param result 처리 결과. 진행 중이면 {@code null}
   * @param totalTokens prompt + completion + reasoning + embedding
   */
  public record TurnRow(
      long id,
      Instant createdAt,
      long animeId,
      int episodeCut,
      String question,
      String result,
      UUID userUid,
      UUID visitorId,
      UUID conversationId,
      long totalTokens) {}

  /**
   * 턴 하나의 전부.
   *
   * @param evidence 저장된 JSON 배열 원문
   * @param costUsdMicro 비용(마이크로달러) — 단가 행이 없는 몫은 0
   */
  public record TurnDetailRow(
      TurnRow turn,
      String answer,
      String evidence,
      String episodeCutBasis,
      int promptTokens,
      int cachedTokens,
      int completionTokens,
      int reasoningTokens,
      int embeddingTokens,
      long costUsdMicro,
      Integer firstSentenceMs,
      Integer durationMs,
      String traceId,
      String model,
      String promptVersion) {}

  /** 대화 한 줄. */
  public record ConversationRow(
      UUID id,
      String title,
      long animeId,
      Instant createdAt,
      Instant lastTurnAt,
      UUID userUid,
      UUID visitorId,
      long turnCount,
      String lastQuestion) {}
}
