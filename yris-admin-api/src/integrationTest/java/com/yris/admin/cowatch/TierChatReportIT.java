package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 티어표 채팅 신고 API. 표는 형제 cowatch-api 마이그레이션(V25)이 만든 것이고, 행은 cowatch-api가 쓰는 모양 그대로 SQL로 심는다.
 *
 * <p>채팅은 원본이 남지 않아 지울 대상이 없다 — 처리 결과는 문제 없음·위반 확인 둘이고, 화면은 신고 행의 복사본만 본다.
 */
class TierChatReportIT extends CowatchIntegrationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String BOARD_UID = "t_0192f3a0c1d27a3b8c4d5e6f7a8b9c0d";

  private static final String AUTHOR_KEY = "visitor:11111111-2222-3333-4444-555555555555";

  private long boardId;

  @BeforeEach
  void insertBoard() {
    boardId = insertBoard(BOARD_UID, "2026 가을 신작 티어");
  }

  @Test
  @DisplayName("같은 메시지 신고는 한 묶음이고, 마지막 신고 늦은 순으로 복사본·티어표 제목·사유별 건수를 낸다")
  void groupsReportsPerMessage() {
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    insertReport(a, "채팅 A", "졸린 펭귄", "visitor:1", "ABUSE", null, "PENDING", null, at(1));
    insertReport(a, "채팅 A", "졸린 펭귄", "member:2", "OTHER", "시비 걸어요", "PENDING", null, at(2));
    insertReport(a, "채팅 A", "졸린 펭귄", "visitor:3", "OTHER", "  ", "PENDING", null, at(3));
    insertReport(b, "채팅 B", "익명 고양이", "visitor:4", "SPOILER", null, "PENDING", null, at(4));

    JsonNode page = json(get("/v1/tier-list/chat-reports"));

    assertThat(messageIds(page)).containsExactly(b.toString(), a.toString());
    assertThat(page.path("total").asLong()).isEqualTo(2);
    assertThat(page.path("pendingTotal").asLong()).isEqualTo(2);
    JsonNode group = page.path("groups").get(1);
    assertThat(group.path("boardId").asString()).isEqualTo(BOARD_UID);
    assertThat(group.path("boardTitle").asString()).isEqualTo("2026 가을 신작 티어");
    assertThat(group.path("authorName").asString()).isEqualTo("졸린 펭귄");
    assertThat(group.path("body").asString()).isEqualTo("채팅 A");
    assertThat(group.path("sentAt").asString()).isEqualTo(at(0).toString());
    assertThat(group.path("reportCount").asLong()).isEqualTo(3);
    assertThat(group.path("reasonCounts"))
        .isEqualTo(MAPPER.readTree("{\"ABUSE\": 1, \"OTHER\": 2}"));
    assertThat(strings(group.path("otherReasons"))).containsExactly("시비 걸어요");
    assertThat(group.path("lastReportedAt").asString()).isEqualTo(at(3).toString());
    assertThat(group.path("resolution").isNull()).isTrue();

    // 어드민 웹 탭 숫자가 부르는 모양 — 한 쪽이 꽉 차 묶음 개수 쿼리가 따로 돈다.
    JsonNode badge = json(get("/v1/tier-list/chat-reports?status=PENDING&page=1&size=1"));
    assertThat(messageIds(badge)).containsExactly(b.toString());
    assertThat(badge.path("total").asLong()).isEqualTo(2);
    assertThat(badge.path("pendingTotal").asLong()).isEqualTo(2);
  }

  @Test
  @DisplayName("응답에 보낸 사람·신고자 키가 어디에도 없고, 이름이 없는 보낸 사람은 null이다")
  void neverExposesIdentityKeys() {
    UUID message = UUID.randomUUID();
    String reporter = "member:99999999-8888-7777-6666-555555555555";
    insertReport(message, "채팅", null, reporter, "ABUSE", null, "PENDING", null, at(1));

    MvcTestResult result = get("/v1/tier-list/chat-reports");
    String raw = new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);

    assertThat(raw).doesNotContain("visitor:", "member:", "authorKey", "reporterKey");
    assertThat(raw).doesNotContain("11111111-2222", "99999999-8888");
    JsonNode group = json(result).path("groups").get(0);
    assertThat(group.path("authorName").isNull()).isTrue();
    assertThat(group.has("member")).as("회원 여부도 키에서 나온 값이라 내리지 않는다").isFalse();
  }

  @Test
  @DisplayName("상태는 묶음을 나누지 않고 그 상태 신고만 센다 — 처리 뒤 새로 들어온 신고는 다시 처리 대기로 보인다")
  void separatesStatesOfOneMessage() {
    UUID message = UUID.randomUUID();
    insertReport(message, "채팅", "익명", "visitor:1", "ABUSE", null, "RESOLVED", "DISMISSED", at(1));
    insertReport(message, "채팅", "익명", "visitor:2", "FLOOD", null, "PENDING", null, at(2));

    JsonNode pending = json(get("/v1/tier-list/chat-reports?status=PENDING"));
    assertThat(pending.path("groups").get(0).path("reportCount").asLong()).isEqualTo(1);
    assertThat(pending.path("groups").get(0).path("reasonCounts"))
        .isEqualTo(MAPPER.readTree("{\"FLOOD\": 1}"));

    JsonNode resolved = json(get("/v1/tier-list/chat-reports?status=RESOLVED"));
    assertThat(messageIds(resolved)).containsExactly(message.toString());
    assertThat(resolved.path("total").asLong()).isEqualTo(1);
    assertThat(resolved.path("pendingTotal").asLong()).isEqualTo(1);
    JsonNode group = resolved.path("groups").get(0);
    assertThat(group.path("reasonCounts")).isEqualTo(MAPPER.readTree("{\"ABUSE\": 1}"));
    assertThat(group.path("resolution").asString()).isEqualTo("DISMISSED");

    assertThat(get("/v1/tier-list/chat-reports?status=DONE"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-query");
  }

  @Test
  @DisplayName("처리는 그 메시지의 처리 대기 행 전체에만 적고, 다시 처리하면 아무것도 바꾸지 않는다")
  void resolvesEveryPendingRowOfMessage() {
    UUID target = UUID.randomUUID();
    UUID other = UUID.randomUUID();
    insertReport(target, "나쁜 말", "익명", "visitor:1", "ABUSE", null, "PENDING", null, at(1));
    insertReport(target, "나쁜 말", "익명", "visitor:2", "FLOOD", null, "PENDING", null, at(2));
    insertReport(target, "나쁜 말", "익명", "visitor:3", "ABUSE", null, "RESOLVED", "DISMISSED", at(0));
    insertReport(other, "다른 말", "익명", "visitor:4", "ABUSE", null, "PENDING", null, at(3));

    assertThat(resolve(target, "CONFIRM")).hasStatusOk();

    assertThat(reports(target))
        .containsExactly(
            Map.of("status", "RESOLVED", "resolution", "CONFIRMED"),
            Map.of("status", "RESOLVED", "resolution", "CONFIRMED"),
            Map.of("status", "RESOLVED", "resolution", "DISMISSED"));
    assertThat(pendingCount(other)).isEqualTo(1);
    assertThat(json(get("/v1/tier-list/chat-reports")).path("pendingTotal").asLong()).isEqualTo(1);
    assertThat(
            json(get("/v1/tier-list/chat-reports?status=RESOLVED"))
                .path("groups")
                .get(0)
                .path("resolution")
                .asString())
        .as("여러 차례면 마지막 처리 결과다")
        .isEqualTo("CONFIRMED");

    assertThat(resolve(target, "DISMISS")).as("처리 대기가 없으면 앞 결과를 덮지 않는다").hasStatusOk();
    assertThat(reports(target).get(0)).containsEntry("resolution", "CONFIRMED");

    assertThat(resolve(other, "DISMISS")).hasStatusOk();
    assertThat(reports(other))
        .containsExactly(Map.of("status", "RESOLVED", "resolution", "DISMISSED"));

    assertThat(audits())
        .containsExactly(
            Map.of(
                "action", "tier_chat_report.confirm",
                "label", "나쁜 말",
                "detail", "{\"messageId\": \"" + target + "\", \"resolvedReports\": 2}"),
            Map.of(
                "action", "tier_chat_report.dismiss",
                "label", "다른 말",
                "detail", "{\"messageId\": \"" + other + "\", \"resolvedReports\": 1}"));
  }

  @Test
  @DisplayName("지운 티어표의 신고도 제목과 함께 남고 처리할 수 있다")
  void keepsReportsOfDeletedBoards() {
    UUID message = UUID.randomUUID();
    insertReport(message, "채팅", "익명", "visitor:1", "ABUSE", null, "PENDING", null, at(1));
    assertThat(
            mvc.delete().uri("/v1/tier-list/boards/{id}", BOARD_UID).session(session()).exchange())
        .hasStatusOk();

    JsonNode group = json(get("/v1/tier-list/chat-reports")).path("groups").get(0);

    assertThat(group.path("boardTitle").asString()).isEqualTo("2026 가을 신작 티어");
    assertThat(resolve(message, "DISMISS")).hasStatusOk();
    assertThat(pendingCount(message)).isZero();
  }

  @Test
  @DisplayName("잘못된 본문은 400이고, 신고가 없는 메시지는 404다")
  void rejectsBadRequests() {
    UUID message = UUID.randomUUID();
    insertReport(message, "채팅", "익명", "visitor:1", "ABUSE", null, "PENDING", null, at(1));

    for (String body :
        List.of(
            "{\"messageId\": \"" + message + "\", \"action\": \"DELETE_COMMENT\"}",
            "{\"messageId\": \"" + message + "\"}",
            "{\"action\": \"DISMISS\"}",
            "{\"messageId\": \"1-1-1-1-1\", \"action\": \"DISMISS\"}",
            "{\"messageId\": \"not-a-uuid\", \"action\": \"DISMISS\"}")) {
      assertThat(post(body))
          .as(body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    assertThat(pendingCount(message)).isEqualTo(1);

    assertThat(resolve(UUID.randomUUID(), "DISMISS"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("tier-chat-report-not-found");
    assertThat(audits()).isEmpty();
  }

  // ─────────────────────────── 재료 ───────────────────────────

  private static Instant at(int minute) {
    return Instant.parse("2026-09-28T00:00:00Z").plusSeconds(60L * minute);
  }

  private long insertBoard(String uid, String title) {
    return cowatchDb
        .sql(
            """
            INSERT INTO tier_board (board_uid, owner_visitor_id, title, comment_count)
            VALUES (:uid, :owner, :title, 0) RETURNING id
            """)
        .param("uid", uid)
        .param("owner", UUID.randomUUID())
        .param("title", title)
        .query(Long.class)
        .single();
  }

  private void insertReport(
      UUID messageId,
      String body,
      String authorName,
      String reporterKey,
      String reason,
      String reasonText,
      String status,
      String resolution,
      Instant createdAt) {
    cowatchDb
        .sql(
            """
            INSERT INTO tier_chat_report
                (board_id, message_id, author_key, author_name, body, sent_at, reporter_key,
                 reason, reason_text, status, resolution, created_at, resolved_at)
            VALUES (:boardId, :messageId, :authorKey, :authorName, :body, :sentAt, :reporterKey,
                    :reason, :reasonText, :status, :resolution, :createdAt, :resolvedAt)
            """)
        .param("boardId", boardId)
        .param("messageId", messageId)
        .param("authorKey", AUTHOR_KEY)
        .param("authorName", authorName)
        .param("body", body)
        .param("sentAt", Timestamp.from(at(0)))
        .param("reporterKey", reporterKey)
        .param("reason", reason)
        .param("reasonText", reasonText)
        .param("status", status)
        .param("resolution", resolution)
        .param("createdAt", Timestamp.from(createdAt))
        .param("resolvedAt", "RESOLVED".equals(status) ? Timestamp.from(createdAt) : null)
        .update();
  }

  /** 그 메시지의 신고 상태·처리 결과 — 늦게 들어온 신고가 앞이다. 처리 끝이면 처리 시각이 찍혀 있어야 한다. */
  private List<Map<String, String>> reports(UUID messageId) {
    return cowatchDb
        .sql(
            """
            SELECT status, resolution, resolved_at FROM tier_chat_report
             WHERE message_id = :id ORDER BY created_at DESC
            """)
        .param("id", messageId)
        .query(
            (rs, rowNum) -> {
              assertThat(rs.getTimestamp("resolved_at")).isNotNull();
              return Map.of(
                  "status", rs.getString("status"), "resolution", rs.getString("resolution"));
            })
        .list();
  }

  private int pendingCount(UUID messageId) {
    return cowatchDb
        .sql(
            """
            SELECT count(*) FROM tier_chat_report
             WHERE message_id = :id AND status = 'PENDING' AND resolution IS NULL
            """)
        .param("id", messageId)
        .query(Integer.class)
        .single();
  }

  private List<Map<String, String>> audits() {
    return adminDb
        .sql(
            """
            SELECT action, target_label, detail::text AS detail FROM admin_audit_log
             WHERE target_type = 'tier_chat_report' ORDER BY id
            """)
        .query(
            (rs, rowNum) ->
                Map.of(
                    "action", rs.getString("action"),
                    "label", rs.getString("target_label"),
                    "detail", rs.getString("detail")))
        .list();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult resolve(UUID messageId, String action) {
    return post("{\"messageId\": \"" + messageId + "\", \"action\": \"" + action + "\"}");
  }

  private MvcTestResult post(String body) {
    return mvc.post()
        .uri("/v1/tier-list/chat-reports/resolve")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static JsonNode json(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return MAPPER.readTree(result.getResponse().getContentAsByteArray());
  }

  private static List<String> messageIds(JsonNode page) {
    List<String> ids = new ArrayList<>();
    page.path("groups").forEach(group -> ids.add(group.path("messageId").asString()));
    return ids;
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    array.forEach(value -> values.add(value.asString()));
    return values;
  }
}
