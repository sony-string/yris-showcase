package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;

/**
 * 「문제없음 확인」을 실제 두 DB 위에서 돌린다 — 200·멱등·404·409·400, 확인 기록, 기록 실패 롤백, 회원 재판정과의 잠금.
 *
 * <p>시계는 공용 바탕의 고정값({@link #NOW})이라 {@code reviewed_at}을 글자 그대로 비교한다.
 */
class NicknameReviewConfirmIT extends MemberIntegrationTest {

  private static final Instant JUDGED_AT = NOW.minusSeconds(3_600);

  private final ExecutorService threads = Executors.newSingleThreadExecutor();

  @AfterEach
  void stopThreads() {
    threads.shutdownNow();
  }

  @Test
  @DisplayName(
      "케이스 37 — 미확인 행이 확인됨(CONFIRM·admin-example·지금)이 되고, 응답은 갱신된 한 줄(키 14개)이다. 점수·기준값·점수 닉네임은 그대로")
  void confirmsUnreviewedRow() {
    Member a = reviewedCandidate();

    Reply reply = confirm(a.uidText(), A_NICKNAME, KYP);

    assertThat(reply.status()).isEqualTo(200);
    JsonNode row = reply.json();
    assertThat(keysOf(row)).hasSize(14);
    assertThat(row.path("uid").asString()).isEqualTo(a.uidText());
    assertThat(row.path("nickname").asString()).isEqualTo(A_NICKNAME);
    assertThat(row.path("nicknameCode").asString()).isEqualTo("507311");
    assertThat(row.path("judgedNickname").asString()).isEqualTo(A_NICKNAME);
    assertThat(row.path("maxScore").decimalValue()).isEqualByComparingTo("0.49");
    assertThat(reply.raw())
        .as("점수·기준값은 저장값 그대로")
        .contains(
            "\"inappropriate\":0.4900,\"political\":0.0000,\"impersonation\":0.0200,"
                + "\"maxScore\":0.4900,")
        .contains(
            "\"thresholds\":{\"inappropriate\":0.650,\"political\":0.300,"
                + "\"impersonation\":0.800}");
    assertThat(row.path("status").asString()).isEqualTo("REVIEWED");
    assertThat(row.path("reviewedVia").asString()).isEqualTo("CONFIRM");
    assertThat(row.path("reviewedBy").asString()).isEqualTo(KYP);
    assertThat(Instant.parse(row.path("reviewedAt").asString())).isEqualTo(NOW);

    Map<String, Object> stored = reviewRow(a);
    assertThat(stored.get("status")).isEqualTo("REVIEWED");
    assertThat(stored.get("reviewed_via")).isEqualTo("CONFIRM");
    assertThat(stored.get("reviewed_by")).isEqualTo(KYP);
    assertThat(instant(stored.get("reviewed_at"))).isEqualTo(NOW);
    assertThat(stored.get("nickname")).isEqualTo(A_NICKNAME);
    assertThat(instant(stored.get("judged_at"))).isEqualTo(JUDGED_AT);
    assertThat(stored.get("inappropriate")).isEqualTo(new BigDecimal("0.4900"));
    assertThat(stored.get("inappropriate_threshold")).isEqualTo(new BigDecimal("0.650"));
    assertThat(stored.get("political_threshold")).isEqualTo(new BigDecimal("0.300"));
    assertThat(stored.get("impersonation_threshold")).isEqualTo(new BigDecimal("0.800"));
  }

  @Test
  @DisplayName(
      "케이스 38 — 확인 기록 1줄: users.nickname_review_confirm · users.id · uid · admin-example · detail.thresholds 세 칸")
  void recordsConfirmRow() {
    Member a = reviewedCandidate();

    confirm(a.uidText(), A_NICKNAME, KYP);

    List<Map<String, Object>> rows = memberAuditRows();
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.getFirst();
    assertThat(row.get("action")).isEqualTo("users.nickname_review_confirm");
    assertThat(row.get("target_type")).isEqualTo("users");
    assertThat(row.get("target_id")).isEqualTo(a.userId());
    assertThat(row.get("target_label")).isEqualTo(a.uidText());
    assertThat(row.get("actor_name")).isEqualTo(KYP);
    JsonNode detail = json(row.get("detail"));
    // jsonb 는 키 순서를 저장하지 않는다 — 순서는 단위 테스트(NicknameReviewWriterTest)가 본다.
    assertThat(keysOf(detail))
        .containsExactlyInAnyOrder(
            "judgedNickname",
            "judgedAt",
            "inappropriate",
            "political",
            "impersonation",
            "thresholds");
    assertThat(detail.path("judgedNickname").asString()).isEqualTo(A_NICKNAME);
    assertThat(Instant.parse(detail.path("judgedAt").asString())).isEqualTo(JUDGED_AT);
    assertThat(detail.path("inappropriate").decimalValue()).isEqualByComparingTo("0.49");
    assertThat(detail.path("impersonation").decimalValue()).isEqualByComparingTo("0.02");
    JsonNode thresholds = detail.path("thresholds");
    assertThat(keysOf(thresholds))
        .containsExactlyInAnyOrder("inappropriate", "political", "impersonation");
    assertThat(thresholds.path("inappropriate").decimalValue()).isEqualByComparingTo("0.65");
    assertThat(thresholds.path("political").decimalValue()).isEqualByComparingTo("0.3");
    assertThat(thresholds.path("impersonation").decimalValue()).isEqualByComparingTo("0.8");
  }

  @Test
  @DisplayName("케이스 39 — 같은 점수 닉네임으로 두 번(다른 어드민) 확인하면 둘 다 200, 처음 확인한 사람·시각이 남고 기록은 1줄")
  void confirmIsIdempotent() {
    Member a = reviewedCandidate();

    Reply first = confirm(a.uidText(), A_NICKNAME, KYP);
    Reply second = confirm(a.uidText(), A_NICKNAME, LEE);

    assertThat(second.status()).isEqualTo(200);
    assertThat(second.json()).isEqualTo(first.json());
    assertThat(second.json().path("reviewedBy").asString()).isEqualTo(KYP);
    assertThat(reviewRow(a).get("reviewed_by")).isEqualTo(KYP);
    assertThat(auditCount("users.nickname_review_confirm")).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 40 — 어드민 닉네임 변경으로 확인된 행(옛 점수 닉네임)을 확인해도 200, NICKNAME_CHANGE 가 그대로 남고 기록 0행")
  void keepsNicknameChangeReview() {
    Member a = reviewedCandidate();
    markReviewed(a, "NICKNAME_CHANGE", LEE, NOW.minusSeconds(60));

    Reply reply = confirm(a.uidText(), A_NICKNAME, KYP);

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("reviewedVia").asString()).isEqualTo("NICKNAME_CHANGE");
    assertThat(reply.json().path("reviewedBy").asString()).isEqualTo(LEE);
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 41 — 그 사이 회원이 바꿔 점수 닉네임이 다르면 409 nickname-review-stale, 행·기록 그대로")
  void rejectsStaleNickname() {
    Member a = reviewedCandidate();

    Reply reply = confirm(a.uidText(), "메오", KYP);

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("nickname-review-stale");
    assertThat(reply.json().path("detail").asString())
        .isEqualTo("judged nickname differs from the current review");
    assertThat(reply.raw()).doesNotContain(A_NICKNAME).doesNotContain("메오");
    assertThat(reviewRow(a).get("status")).isEqualTo("UNREVIEWED");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 41 — 확인된 행이어도 점수 닉네임(밤하늘)이 본문(아리스)과 다르면 409, 확인자·경로 그대로")
  void rejectsStaleNicknameOnReviewedRow() {
    Member a = insertMember(MemberSpec.of("밤하늘", 1, NOW.minusSeconds(86_400)));
    insertReview(a, "밤하늘", "0.4900", "0.0000", "0.0200", JUDGED_AT);
    markReviewed(a, "CONFIRM", LEE, NOW.minusSeconds(60));

    Reply reply = confirm(a.uidText(), "아리스", KYP);

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("nickname-review-stale");
    Map<String, Object> stored = reviewRow(a);
    assertThat(stored.get("reviewed_by")).isEqualTo(LEE);
    assertThat(stored.get("reviewed_via")).isEqualTo("CONFIRM");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName(
      "케이스 42 — 판정 행 없음 · 탈퇴 · 없는 uid · 대문자 uid · 정식 표기 아닌 uid 는 404 nickname-review-not-found, 기록 0행")
  void rejectsMissingReview() {
    Member noRow = memberA();
    Member gone = insertMember(MemberSpec.of("탈퇴", 1, NOW.minusSeconds(86_400)));
    insertReview(gone, "탈퇴", "0.1000", "0.0000", "0.0000", JUDGED_AT);
    withdraw(gone);
    Member live = insertMember(MemberSpec.of("대문자", 2, NOW.minusSeconds(86_400)));
    insertReview(live, "대문자", "0.1000", "0.0000", "0.0000", JUDGED_AT);

    List<Reply> replies =
        List.of(
            confirm(noRow.uidText(), A_NICKNAME, KYP),
            confirm(gone.uidText(), "탈퇴", KYP),
            confirm(UUID.randomUUID().toString(), A_NICKNAME, KYP),
            confirm(live.uidText().toUpperCase(Locale.ROOT), "대문자", KYP),
            confirm("abc", A_NICKNAME, KYP));

    for (Reply reply : replies) {
      assertThat(reply.status()).isEqualTo(404);
      assertThat(reply.type()).isEqualTo("nickname-review-not-found");
      assertThat(reply.json().path("detail").asString()).isEqualTo("nickname review not found");
    }
    assertThat(reviewRow(gone).get("status")).isEqualTo("UNREVIEWED");
    assertThat(reviewRow(live).get("status")).isEqualTo("UNREVIEWED");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("400 invalid-request — judgedNickname 이 빈칸·없음이면 DB 를 보지 않고 거절")
  void rejectsBlankJudgedNickname() {
    Member a = reviewedCandidate();

    for (Reply reply :
        List.of(
            confirm(a.uidText(), "  ", KYP),
            send("POST", "/v1/nickname-reviews/" + a.uidText() + "/confirm", "{}", KYP))) {
      assertThat(reply.status()).isEqualTo(400);
      assertThat(reply.type()).isEqualTo("invalid-request");
      assertThat(reply.json().path("detail").asString()).isEqualTo("judgedNickname is invalid");
    }
    assertThat(reviewRow(a).get("status")).isEqualTo("UNREVIEWED");
  }

  @Test
  @DisplayName("케이스 44 — 기록 INSERT 가 실패하면 503, core 도 롤백돼 행은 미확인 그대로")
  void rollsBackCoreWhenRecordFails() {
    Member a = reviewedCandidate();
    willThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .given(adminAuditLogRepository)
        .save(any());

    Reply reply = confirm(a.uidText(), A_NICKNAME, KYP);

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    Map<String, Object> stored = reviewRow(a);
    assertThat(stored.get("status")).isEqualTo("UNREVIEWED");
    assertThat(stored.get("reviewed_by")).isNull();
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 47 — 확인 뒤 목록: 기본(미확인)에서 빠지고 REVIEWED 에 나온다")
  void leavesUnreviewedListAfterConfirm() {
    Member a = reviewedCandidate();

    confirm(a.uidText(), A_NICKNAME, KYP);

    assertThat(reviews("").json().path("totalCount").asLong()).isZero();
    assertThat(reviews("status=REVIEWED").json().path("items").get(0).path("uid").asString())
        .isEqualTo(a.uidText());
  }

  @Test
  @DisplayName("케이스 46 — 회원 재판정(core-api)이 판정 행을 덮어쓰는 중이면 그 커밋을 기다렸다가 새 닉네임과 비교해 409")
  void waitsForRejudgeThenRejectsStale() throws Exception {
    Member a = reviewedCandidate();

    Reply reply;
    try (Connection holder = coreDataSource.getConnection()) {
      holder.setAutoCommit(false);
      try (PreparedStatement statement =
          holder.prepareStatement(
              """
              UPDATE nickname_ai_review
                 SET nickname = '메오', inappropriate = 0.1, judged_at = now()
               WHERE user_profile_id = (SELECT id FROM user_profiles WHERE user_id = ?)
              """)) {
        statement.setLong(1, a.userId());
        assertThat(statement.executeUpdate()).isEqualTo(1);
      }
      long waitingBefore = waitingLocks();
      Future<Reply> pending = threads.submit(() -> confirm(a.uidText(), A_NICKNAME, KYP));
      awaitWaitingLock(waitingBefore, pending);
      holder.commit();
      reply = pending.get(30, TimeUnit.SECONDS);
    }

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("nickname-review-stale");
    assertThat(reviewRow(a).get("status")).isEqualTo("UNREVIEWED");
    assertThat(auditTotal()).isZero();
  }

  /** 공통 준비의 회원 A + 미확인 판정 행(점수 닉네임 = 지금 닉네임, 최댓값 0.49). */
  private Member reviewedCandidate() {
    Member a = memberA();
    insertReview(a, A_NICKNAME, "0.4900", "0.0000", "0.0200", JUDGED_AT);
    return a;
  }

  /** 요청이 잠금 대기에 들어갈 때까지 {@code pg_locks}를 본다({@code MemberConcurrencyIT}와 같은 방식). */
  private void awaitWaitingLock(long waitingBefore, Future<Reply> reply) {
    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
    while (System.nanoTime() < deadline) {
      if (waitingLocks() > waitingBefore) {
        return;
      }
      assertThat(reply.isDone()).as("요청이 잠금을 기다리지 않고 끝났다").isFalse();
      Thread.onSpinWait();
    }
    throw new AssertionError("20초 안에 잠금 대기가 보이지 않았다");
  }

  private long waitingLocks() {
    return coreDb
        .sql(
            """
            SELECT count(*) FROM pg_locks l
              JOIN pg_stat_activity a ON a.pid = l.pid
             WHERE NOT l.granted AND a.datname = current_database()
            """)
        .query(Long.class)
        .single();
  }
}
