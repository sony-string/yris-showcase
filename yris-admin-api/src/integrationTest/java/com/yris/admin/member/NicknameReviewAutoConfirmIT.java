package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 어드민 닉네임 변경의 자동 확인 — 같은 core 쓰기 트랜잭션에서 판정 행을 {@code REVIEWED}·{@code NICKNAME_CHANGE}로 바꾼다. 행이 없으면
 * 아무것도 하지 않고, 변경의 응답·기록은 그대로다.
 */
class NicknameReviewAutoConfirmIT extends MemberIntegrationTest {

  @Test
  @DisplayName(
      "케이스 51 — 미확인 행은 변경 200 과 함께 확인됨(NICKNAME_CHANGE·admin-example·지금), 점수·기준값·점수 닉네임은 그대로, 기록은 변경 1줄뿐")
  void marksUnreviewedRowReviewed() {
    Member a = memberA();
    insertReview(a, A_NICKNAME, "0.6000", "0.1000", "0.0000", NOW.minusSeconds(3_600));

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(200);
    assertThat(keysOf(reply.json())).containsExactlyInAnyOrder("nickname", "nicknameCode");
    Map<String, Object> stored = reviewRow(a);
    assertThat(stored.get("status")).isEqualTo("REVIEWED");
    assertThat(stored.get("reviewed_via")).isEqualTo("NICKNAME_CHANGE");
    assertThat(stored.get("reviewed_by")).isEqualTo(KYP);
    assertThat(instant(stored.get("reviewed_at"))).isEqualTo(NOW);
    assertThat(stored.get("nickname")).isEqualTo(A_NICKNAME);
    assertThat((BigDecimal) stored.get("max_score")).isEqualByComparingTo("0.6");
    assertThat(stored.get("inappropriate_threshold")).isEqualTo(new BigDecimal("0.650"));
    assertThat(stored.get("political_threshold")).isEqualTo(new BigDecimal("0.300"));
    assertThat(stored.get("impersonation_threshold")).isEqualTo(new BigDecimal("0.800"));
    assertThat(instant(stored.get("judged_at"))).isEqualTo(NOW.minusSeconds(3_600));
    assertThat(auditTotal()).as("자동 확인은 별도 기록 없이 변경 1줄뿐").isEqualTo(1);
    assertThat(auditCount("users.nickname_change")).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 52 — 이미 확인된 행은 다른 어드민의 CONFIRM 도 이번 변경(NICKNAME_CHANGE·admin-example)으로 덮는다")
  void overwritesEarlierConfirm() {
    Member a = memberA();
    insertReview(a, A_NICKNAME, "0.6000", "0.1000", "0.0000", NOW.minusSeconds(3_600));
    markReviewed(a, "CONFIRM", LEE, NOW.minusSeconds(1_800));

    assertThat(change(a.uidText(), bodyB()).status()).isEqualTo(200);

    Map<String, Object> stored = reviewRow(a);
    assertThat(stored.get("reviewed_via")).isEqualTo("NICKNAME_CHANGE");
    assertThat(stored.get("reviewed_by")).isEqualTo(KYP);
    assertThat(instant(stored.get("reviewed_at"))).isEqualTo(NOW);
  }

  @Test
  @DisplayName("케이스 53 — 판정 행이 없으면 변경은 그대로 200, 행은 생기지 않고 기록은 변경 1줄뿐")
  void leavesMissingRowAlone() {
    Member a = memberA();

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(200);
    assertThat(profileRow(a).get("nickname")).isEqualTo("아리스");
    assertThat(reviewRow(a)).isNull();
    assertThat(coreCount("nickname_ai_review")).isZero();
    assertThat(auditTotal()).isEqualTo(1);
    assertThat(auditCount("users.nickname_change")).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 54 — 변경이 409 로 끝나면 판정 행도 그대로 미확인이다(같은 트랜잭션)")
  void keepsRowWhenChangeIsRejected() {
    Member a = memberA();
    insertReview(a, A_NICKNAME, "0.6000", "0.1000", "0.0000", NOW.minusSeconds(3_600));
    setNickname(a, "메오", 777_777L);

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reviewRow(a).get("status")).isEqualTo("UNREVIEWED");
    assertThat(reviewRow(a).get("reviewed_by")).isNull();
  }

  @Test
  @DisplayName("케이스 55 — 다른 회원의 판정 행은 건드리지 않는다")
  void touchesOnlyThatMember() {
    Member a = memberA();
    Member other = insertMember(MemberSpec.of("다른회원", 1, NOW.minusSeconds(86_400)));
    insertReview(a, A_NICKNAME, "0.6000", "0.1000", "0.0000", NOW.minusSeconds(3_600));
    insertReview(other, "다른회원", "0.3000", "0.0000", "0.0000", NOW.minusSeconds(3_600));

    assertThat(change(a.uidText(), bodyB()).status()).isEqualTo(200);

    assertThat(reviewRow(other).get("status")).isEqualTo("UNREVIEWED");
  }
}
