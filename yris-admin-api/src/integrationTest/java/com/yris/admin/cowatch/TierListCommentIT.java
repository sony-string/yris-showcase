package com.yris.admin.cowatch;

import static org.assertj.core.api.Assertions.assertThat;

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
 * 티어리스트 댓글·신고 API(SPEC-FDH-392-admin-api 케이스 12~17). 표는 형제 cowatch-api 마이그레이션, 회원은 형제 core-api
 * 마이그레이션이 만든 것이다.
 *
 * <p>같이보기 IT와 같은 바탕(같은 컨텍스트)을 쓴다. 댓글·신고 행은 cowatch-api가 쓰는 모양 그대로 SQL로 심는다.
 */
class TierListCommentIT extends CowatchIntegrationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final String BOARD_UID = "t_0192f3a0c1d27a3b8c4d5e6f7a8b9c0d";

  private long boardId;

  @BeforeEach
  void insertBoard() {
    boardId =
        cowatchDb
            .sql(
                """
                INSERT INTO tier_board (board_uid, owner_visitor_id, title, comment_count)
                VALUES (:uid, :owner, '2026 가을 신작 티어', 0) RETURNING id
                """)
            .param("uid", BOARD_UID)
            .param("owner", UUID.randomUUID())
            .query(Long.class)
            .single();
  }

  @Test
  @DisplayName("케이스 12 — 댓글·답글을 최신순으로 내고, 회원은 지금 닉네임·탈퇴면 null, 비회원은 그 이름, 신고 수는 처리 끝까지 센다")
  void listsNewestFirstWithAuthors() {
    UUID sleepy = insertMember("졸린 펭귄", false);
    UUID gone = insertMember("떠난 사람", true);
    long first = insertMemberComment(null, sleepy, "프리렌이 S죠");
    long second = insertGuestComment(null, "익명 고양이", "체인소 맨은 A");
    long reply = insertMemberComment(first, gone, "동의합니다");
    long removed = insertGuestComment(null, "지운 사람", "지운 글");
    markDeleted(removed);
    insertReport(
        first, "visitor:a", "ABUSE", null, "PENDING", Instant.parse("2026-09-28T01:00:00Z"));
    insertReport(
        first, "visitor:b", "SPOILER", null, "RESOLVED", Instant.parse("2026-09-28T02:00:00Z"));

    JsonNode page = json(get("/v1/tier-list/comments"));

    assertThat(ids(page.path("comments"))).containsExactly(removed, reply, second, first);
    assertThat(page.path("total").asLong()).isEqualTo(4);
    JsonNode firstRow = page.path("comments").get(3);
    assertThat(firstRow.path("boardId").asString()).isEqualTo(BOARD_UID);
    assertThat(firstRow.path("boardTitle").asString()).isEqualTo("2026 가을 신작 티어");
    assertThat(firstRow.path("authorName").asString()).isEqualTo("졸린 펭귄");
    assertThat(firstRow.path("member").asBoolean()).isTrue();
    assertThat(firstRow.path("reportCount").asLong()).isEqualTo(2);
    assertThat(firstRow.path("parentId").isNull()).isTrue();
    JsonNode replyRow = page.path("comments").get(1);
    assertThat(replyRow.path("parentId").asLong()).isEqualTo(first);
    assertThat(replyRow.path("authorName").isNull()).as("탈퇴한 회원").isTrue();
    assertThat(replyRow.path("member").asBoolean()).isTrue();
    JsonNode guestRow = page.path("comments").get(2);
    assertThat(guestRow.path("authorName").asString()).isEqualTo("익명 고양이");
    assertThat(guestRow.path("member").asBoolean()).isFalse();
    assertThat(guestRow.path("reportCount").asLong()).isZero();
    JsonNode removedRow = page.path("comments").get(0);
    assertThat(removedRow.path("deleted").asBoolean()).isTrue();
    assertThat(removedRow.path("body").asString()).isEqualTo("지운 글");

    JsonNode secondPage = json(get("/v1/tier-list/comments?page=2&size=1"));
    assertThat(ids(secondPage.path("comments"))).as("쪽을 넘겨도 개수 쿼리가 돈다").containsExactly(reply);
    assertThat(secondPage.path("total").asLong()).isEqualTo(4);
  }

  @Test
  @DisplayName("케이스 13 — status는 삭제 여부로, q는 본문·비회원 이름·회원 닉네임으로 거르고 아무 회원과도 안 맞는 q도 돈다")
  void filtersByStatusAndSearch() {
    UUID sleepy = insertMember("졸린 펭귄", false);
    long member = insertMemberComment(null, sleepy, "프리렌이 S죠");
    long guest = insertGuestComment(null, "익명 고양이", "체인소 맨은 A");
    long removed = insertGuestComment(null, "지운 사람", "펭귄 이야기");
    markDeleted(removed);

    assertThat(ids(json(get("/v1/tier-list/comments?status=VISIBLE")).path("comments")))
        .containsExactly(guest, member);
    assertThat(ids(json(get("/v1/tier-list/comments?status=DELETED")).path("comments")))
        .containsExactly(removed);
    assertThat(ids(json(get("/v1/tier-list/comments?q=펭귄")).path("comments")))
        .as("회원 닉네임과 본문이 함께 걸린다")
        .containsExactly(removed, member);
    assertThat(ids(json(get("/v1/tier-list/comments?q=고양이")).path("comments")))
        .containsExactly(guest);
    assertThat(ids(json(get("/v1/tier-list/comments?q=체인소 맨")).path("comments")))
        .containsExactly(guest);
    JsonNode none = json(get("/v1/tier-list/comments?q=아무도없는말"));
    assertThat(none.path("comments").isEmpty()).isTrue();
    assertThat(none.path("total").asLong()).isZero();
    assertThat(get("/v1/tier-list/comments?status=HIDDEN"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-query");
  }

  @Test
  @DisplayName("케이스 14 — 관리자 삭제는 한 번만 카운트를 내리고(답글이면 부모 답글 수도) 처리 대기 신고만 COMMENT_DELETED로 옮긴다")
  void deletesCommentsAndKeepsCounts() {
    long top = insertGuestComment(null, "익명", "최상위");
    long reply = insertGuestComment(top, "익명", "답글");
    long other = insertGuestComment(null, "익명", "다른 댓글");
    setCounts(3, top, 1);
    insertReport(top, "visitor:a", "ABUSE", null, "PENDING", Instant.parse("2026-09-28T01:00:00Z"));
    insertReport(
        top, "visitor:b", "FLOOD", null, "RESOLVED", Instant.parse("2026-09-28T00:00:00Z"));

    assertThat(deleteComment(reply)).hasStatusOk();
    assertThat(commentCount()).isEqualTo(2);
    assertThat(replyCount(top)).isZero();

    assertThat(deleteComment(top)).hasStatusOk();
    assertThat(commentCount()).isEqualTo(1);
    assertThat(isDeleted(top)).isTrue();
    assertThat(reports(top))
        .containsExactly(
            Map.of("status", "RESOLVED", "resolution", "COMMENT_DELETED"),
            Map.of("status", "RESOLVED", "resolution", "DISMISSED"));

    assertThat(deleteComment(top)).as("이미 지운 댓글").hasStatusOk();
    assertThat(commentCount()).as("다시 지워도 카운트는 그대로").isEqualTo(1);
    assertThat(isDeleted(other)).isFalse();
    assertThat(auditActions()).containsExactly("tier_comment.delete", "tier_comment.delete");

    assertThat(deleteComment(999_999L))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("tier-comment-not-found");
  }

  @Test
  @DisplayName("케이스 15 — 신고 묶음은 상태별로 댓글마다 하나, 마지막 신고 늦은 순이고 사유·기타 글은 그 상태 신고만 센다")
  void groupsReportsPerComment() {
    long a = insertGuestComment(null, "익명", "댓글 A");
    long b = insertGuestComment(null, "익명", "댓글 B");
    insertReport(a, "visitor:1", "ABUSE", null, "PENDING", at(1));
    insertReport(a, "visitor:2", "OTHER", "광고 같아요", "PENDING", at(2));
    insertReport(a, "visitor:3", "OTHER", "도배예요", "PENDING", at(3));
    insertReport(a, "visitor:4", "SPOILER", null, "RESOLVED", at(0));
    insertReport(b, "visitor:5", "SPOILER", null, "PENDING", at(4));

    JsonNode pending = json(get("/v1/tier-list/reports"));
    assertThat(groupIds(pending)).containsExactly(b, a);
    assertThat(pending.path("total").asLong()).isEqualTo(2);
    assertThat(pending.path("pendingTotal").asLong()).isEqualTo(2);
    JsonNode groupA = pending.path("groups").get(1);
    assertThat(groupA.path("reportCount").asLong()).isEqualTo(3);
    assertThat(groupA.path("reasonCounts"))
        .isEqualTo(MAPPER.readTree("{\"ABUSE\": 1, \"OTHER\": 2}"));
    assertThat(strings(groupA.path("otherReasons"))).containsExactly("도배예요", "광고 같아요");
    assertThat(groupA.path("lastReportedAt").asString()).isEqualTo(at(3).toString());
    assertThat(groupA.path("boardId").asString()).isEqualTo(BOARD_UID);
    assertThat(groupA.path("body").asString()).isEqualTo("댓글 A");
    assertThat(groupA.path("authorName").asString()).isEqualTo("익명");

    // 어드민 웹 배지가 부르는 모양 — 한 쪽이 꽉 차 묶음 개수 쿼리가 따로 돈다.
    JsonNode badge = json(get("/v1/tier-list/reports?status=PENDING&page=1&size=1"));
    assertThat(groupIds(badge)).containsExactly(b);
    assertThat(badge.path("total").asLong()).isEqualTo(2);
    assertThat(badge.path("pendingTotal").asLong()).isEqualTo(2);

    JsonNode resolved = json(get("/v1/tier-list/reports?status=RESOLVED"));
    assertThat(groupIds(resolved)).containsExactly(a);
    assertThat(resolved.path("total").asLong()).isEqualTo(1);
    assertThat(resolved.path("pendingTotal").asLong()).isEqualTo(2);
    assertThat(resolved.path("groups").get(0).path("reportCount").asLong()).isEqualTo(1);
    assertThat(resolved.path("groups").get(0).path("reasonCounts"))
        .isEqualTo(MAPPER.readTree("{\"SPOILER\": 1}"));
  }

  @Test
  @DisplayName("케이스 16 — 기타 사유 글은 비지 않은 것만 최신순 5개까지다")
  void capsOtherReasons() {
    long comment = insertGuestComment(null, "익명", "도배 댓글");
    for (int index = 1; index <= 7; index++) {
      insertReport(comment, "visitor:" + index, "OTHER", "사유" + index, "PENDING", at(index));
    }
    insertReport(comment, "visitor:blank", "OTHER", "  ", "PENDING", at(8));

    JsonNode group = json(get("/v1/tier-list/reports")).path("groups").get(0);

    assertThat(group.path("reportCount").asLong()).isEqualTo(8);
    assertThat(strings(group.path("otherReasons")))
        .containsExactly("사유7", "사유6", "사유5", "사유4", "사유3");
  }

  @Test
  @DisplayName(
      "케이스 17 — DISMISS는 처리 대기만 DISMISSED로, DELETE_COMMENT는 관리자 삭제와 같고, 잘못된 본문은 400·없는 댓글은 404다")
  void resolvesReports() {
    long a = insertGuestComment(null, "익명", "댓글 A");
    long b = insertGuestComment(null, "익명", "댓글 B");
    setCounts(2, a, 0);
    insertReport(a, "visitor:1", "ABUSE", null, "PENDING", at(1));
    insertReport(b, "visitor:2", "FLOOD", null, "PENDING", at(2));

    assertThat(resolve("{\"commentId\": " + a + ", \"action\": \"DISMISS\"}")).hasStatusOk();
    assertThat(reports(a)).containsExactly(Map.of("status", "RESOLVED", "resolution", "DISMISSED"));
    assertThat(isDeleted(a)).isFalse();
    assertThat(json(get("/v1/tier-list/reports")).path("pendingTotal").asLong()).isEqualTo(1);
    assertThat(resolve("{\"commentId\": " + a + ", \"action\": \"DISMISS\"}"))
        .as("처리 대기 신고가 없으면 아무것도 바꾸지 않는다")
        .hasStatusOk();

    assertThat(resolve("{\"commentId\": " + b + ", \"action\": \"DELETE_COMMENT\"}")).hasStatusOk();
    assertThat(isDeleted(b)).isTrue();
    assertThat(commentCount()).isEqualTo(1);
    assertThat(reports(b))
        .containsExactly(Map.of("status", "RESOLVED", "resolution", "COMMENT_DELETED"));
    assertThat(auditActions())
        .containsExactly("tier_comment.reports_dismiss", "tier_comment.delete");

    for (String body :
        List.of(
            "{\"commentId\": " + a + ", \"action\": \"BAN\"}",
            "{\"action\": \"DISMISS\"}",
            "{\"commentId\": \"" + a + "\", \"action\": \"DISMISS\"}")) {
      assertThat(resolve(body))
          .as(body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    assertThat(resolve("{\"commentId\": 999999, \"action\": \"DISMISS\"}"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("tier-comment-not-found");
  }

  // ─────────────────────────── 재료 ───────────────────────────

  private static Instant at(int minute) {
    return Instant.parse("2026-09-28T00:00:00Z").plusSeconds(60L * minute);
  }

  /** 회원 한 명 — 계정·프로필. {@code withdrawn}이면 탈퇴 표시를 찍는다. */
  private UUID insertMember(String nickname, boolean withdrawn) {
    UUID uid = UUID.randomUUID();
    long userId =
        coreDb
            .sql(
                """
                INSERT INTO users (uid, name, created_at, updated_at, deleted_at)
                VALUES (:uid, :name, :at, :at, :deletedAt) RETURNING id
                """)
            .param("uid", uid)
            .param("name", nickname)
            .param("at", Timestamp.from(NOW))
            .param("deletedAt", withdrawn ? Timestamp.from(NOW) : null)
            .query(Long.class)
            .single();
    coreDb
        .sql(
            """
            INSERT INTO user_profiles (user_id, nickname, nickname_code, created_at, updated_at)
            VALUES (:userId, :nickname, 1, :at, :at)
            """)
        .param("userId", userId)
        .param("nickname", nickname)
        .param("at", Timestamp.from(NOW))
        .update();
    return uid;
  }

  private long insertMemberComment(Long parentId, UUID memberId, String body) {
    return cowatchDb
        .sql(
            """
            INSERT INTO tier_comment (board_id, parent_id, member_id, body)
            VALUES (:boardId, :parentId, :memberId, :body) RETURNING id
            """)
        .param("boardId", boardId)
        .param("parentId", parentId)
        .param("memberId", memberId)
        .param("body", body)
        .query(Long.class)
        .single();
  }

  private long insertGuestComment(Long parentId, String guestName, String body) {
    return cowatchDb
        .sql(
            """
            INSERT INTO tier_comment (board_id, parent_id, guest_name, password_hash, body)
            VALUES (:boardId, :parentId, :guestName, '$2a$10$hash', :body) RETURNING id
            """)
        .param("boardId", boardId)
        .param("parentId", parentId)
        .param("guestName", guestName)
        .param("body", body)
        .query(Long.class)
        .single();
  }

  private void markDeleted(long commentId) {
    cowatchDb
        .sql("UPDATE tier_comment SET deleted_at = now() WHERE id = :id")
        .param("id", commentId)
        .update();
  }

  private void insertReport(
      long commentId,
      String reporterKey,
      String reason,
      String reasonText,
      String status,
      Instant createdAt) {
    boolean resolved = "RESOLVED".equals(status);
    cowatchDb
        .sql(
            """
            INSERT INTO tier_comment_report
                (comment_id, reporter_key, reason, reason_text, status, resolution, created_at,
                 resolved_at)
            VALUES (:commentId, :reporterKey, :reason, :reasonText, :status, :resolution,
                    :createdAt, :resolvedAt)
            """)
        .param("commentId", commentId)
        .param("reporterKey", reporterKey)
        .param("reason", reason)
        .param("reasonText", reasonText)
        .param("status", status)
        .param("resolution", resolved ? "DISMISSED" : null)
        .param("createdAt", Timestamp.from(createdAt))
        .param("resolvedAt", resolved ? Timestamp.from(createdAt) : null)
        .update();
  }

  /** 티어표 댓글 수와 한 댓글의 답글 수를 맞춰 둔다 — cowatch-api가 쓰기 때 맞추는 값이다. */
  private void setCounts(int comments, long commentId, int replies) {
    cowatchDb
        .sql("UPDATE tier_board SET comment_count = :count WHERE id = :id")
        .param("count", comments)
        .param("id", boardId)
        .update();
    cowatchDb
        .sql("UPDATE tier_comment SET reply_count = :count WHERE id = :id")
        .param("count", replies)
        .param("id", commentId)
        .update();
  }

  private int commentCount() {
    return cowatchDb
        .sql("SELECT comment_count FROM tier_board WHERE id = :id")
        .param("id", boardId)
        .query(Integer.class)
        .single();
  }

  private int replyCount(long commentId) {
    return cowatchDb
        .sql("SELECT reply_count FROM tier_comment WHERE id = :id")
        .param("id", commentId)
        .query(Integer.class)
        .single();
  }

  private boolean isDeleted(long commentId) {
    return cowatchDb
        .sql("SELECT deleted_at IS NOT NULL FROM tier_comment WHERE id = :id")
        .param("id", commentId)
        .query(Boolean.class)
        .single();
  }

  /** 그 댓글의 신고 상태·처리 결과 — 늦게 들어온 신고가 앞이다. 처리 끝이면 처리 시각이 찍혀 있어야 한다. */
  private List<Map<String, String>> reports(long commentId) {
    return cowatchDb
        .sql(
            """
            SELECT status, resolution, resolved_at FROM tier_comment_report
             WHERE comment_id = :id ORDER BY created_at DESC
            """)
        .param("id", commentId)
        .query(
            (rs, rowNum) -> {
              assertThat(rs.getTimestamp("resolved_at") != null)
                  .isEqualTo("RESOLVED".equals(rs.getString("status")));
              return Map.of(
                  "status", rs.getString("status"), "resolution", rs.getString("resolution"));
            })
        .list();
  }

  private List<String> auditActions() {
    return adminDb
        .sql("SELECT action FROM admin_audit_log WHERE target_type = 'tier_comment' ORDER BY id")
        .query(String.class)
        .list();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private MvcTestResult deleteComment(long commentId) {
    return mvc.post()
        .uri("/v1/tier-list/comments/{id}/deletion", commentId)
        .session(session())
        .exchange();
  }

  private MvcTestResult resolve(String body) {
    return mvc.post()
        .uri("/v1/tier-list/reports/resolve")
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static JsonNode json(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return MAPPER.readTree(result.getResponse().getContentAsByteArray());
  }

  private static List<Long> ids(JsonNode comments) {
    List<Long> ids = new ArrayList<>();
    comments.forEach(comment -> ids.add(comment.path("id").asLong()));
    return ids;
  }

  private static List<Long> groupIds(JsonNode page) {
    List<Long> ids = new ArrayList<>();
    page.path("groups").forEach(group -> ids.add(group.path("commentId").asLong()));
    return ids;
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    array.forEach(value -> values.add(value.asString()));
    return values;
  }
}
