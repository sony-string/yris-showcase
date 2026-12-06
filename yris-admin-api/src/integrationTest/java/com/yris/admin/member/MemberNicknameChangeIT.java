package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willReturn;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 닉네임 변경을 실제 두 DB 위에서 돌린다(SPEC-FDH-294-admin-be §2 닉네임 변경, 케이스 28~30·39·40·44~50·52).
 *
 * <p>«바뀜 없음»은 A 프로필의 닉네임·코드·{@code updated_at}이 그대로이고 변경 행이 0인 것이다(SPEC §4 공통 준비).
 */
class MemberNicknameChangeIT extends MemberIntegrationTest {

  @Test
  @DisplayName(
      "케이스 28 — A + B(사유 앞뒤 공백): 200 · 키 둘 · 아리스 · 6자리 코드 = 행 코드 · updated_at 늦어짐 · 성별·국가·생년월일 그대로")
  void changesNickname() {
    Member a = memberA();
    Map<String, Object> before = profileRow(a);

    Reply reply = change(a.uidText(), bodyB("아리스", " 전화번호 포함 "));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(keysOf(reply.json())).containsExactlyInAnyOrder("nickname", "nicknameCode");
    assertThat(reply.json().path("nickname").asString()).isEqualTo("아리스");
    String code = reply.json().path("nicknameCode").asString();
    assertThat(code).matches("^[0-9]{6}$");
    Map<String, Object> after = profileRow(a);
    assertThat(after.get("nickname")).isEqualTo("아리스");
    assertThat(after.get("nickname_code")).isEqualTo(Long.parseLong(code));
    assertThat(instant(after.get("updated_at"))).isAfter(instant(before.get("updated_at")));
    assertThat(after.get("updated_at").toString())
        .isNotEqualTo(before.get("updated_at").toString());
    assertThat(after.get("gender")).isEqualTo("FEMALE");
    assertThat(after.get("country_code")).isEqualTo("KR");
    assertThat(localDate(after.get("birth_date"))).isEqualTo(LocalDate.of(2000, 1, 1));
  }

  @Test
  @DisplayName(
      "케이스 29 — 변경 행 1개: users.nickname_change · users · A · admin-example · detail 전후 값과 다듬은 사유")
  void recordsChangeRow() {
    Member a = memberA();

    Reply reply = change(a.uidText(), bodyB("아리스", " 전화번호 포함 "));
    String code = reply.json().path("nicknameCode").asString();

    List<Map<String, Object>> rows = memberAuditRows();
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.getFirst();
    assertThat(row.get("action")).isEqualTo("users.nickname_change");
    assertThat(row.get("target_type")).isEqualTo("users");
    assertThat(row.get("target_id")).isEqualTo(a.userId());
    assertThat(row.get("target_label")).isEqualTo(a.uidText());
    assertThat(row.get("actor_name")).isEqualTo("admin-example");
    assertThat(json(row.get("detail")))
        .isEqualTo(
            objectMapper.readTree(changeDetail(A_NICKNAME, "507311", "아리스", code, "전화번호 포함")));
  }

  @Test
  @DisplayName("케이스 30 — 본문의 actorName admin-evil 은 무시되고 기록 행위자는 세션의 admin-example 다")
  void ignoresActorInBody() {
    Member a = memberA();
    String forged = bodyB().replace("{", "{\"actorName\":\"admin-evil\",");

    assertThat(change(a.uidText(), forged).status()).isEqualTo(200);

    assertThat(memberAuditRows().getFirst().get("actor_name")).isEqualTo("admin-example");
  }

  @Test
  @DisplayName("케이스 39 — 대소문자를 그대로 저장한다(Aris)")
  void storesNicknameAsGiven() {
    Member a = memberA();

    assertThat(change(a.uidText(), bodyB("Aris", "사유")).status()).isEqualTo(200);

    assertThat(profileRow(a).get("nickname")).isEqualTo("Aris");
  }

  @Test
  @DisplayName("케이스 40 — 금칙어 검사를 하지 않는다(회원 경로가 막는 바보짱도 저장)")
  void skipsModeration() {
    Member a = memberA();

    assertThat(change(a.uidText(), bodyB("바보짱", "사유")).status()).isEqualTo(200);

    assertThat(profileRow(a).get("nickname")).isEqualTo("바보짱");
  }

  @Test
  @DisplayName("케이스 44 — 발급 코드 123 은 응답 000123 · 행 123 · 기록 to 000123")
  void padsIssuedCode() {
    Member a = memberA();
    willReturn(123).given(nicknameRules).drawCode();

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.json().path("nicknameCode").asString()).isEqualTo("000123");
    assertThat(profileRow(a).get("nickname_code")).isEqualTo(123L);
    JsonNode detail = json(memberAuditRows().getFirst().get("detail"));
    assertThat(detail.path("nicknameCode").path("to").asString()).isEqualTo("000123");
    assertThat(detail.path("nicknameCode").path("from").asString()).isEqualTo("507311");
  }

  @Test
  @DisplayName("케이스 45 — 탈퇴한 A 는 404 member-withdrawn, 바뀜 없음")
  void rejectsWithdrawnMember() {
    Member a = memberA();
    withdraw(a);
    Map<String, Object> before = profileRow(a);

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.type()).isEqualTo("member-withdrawn");
    assertUnchanged(a, before);
  }

  @Test
  @DisplayName("케이스 46 — users 행이 없는 정식 uid 는 404 member-not-found, 기록 0행")
  void rejectsUnknownMember() {
    Reply reply = change(UUID.randomUUID().toString(), bodyB());

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.type()).isEqualTo("member-not-found");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 47 — 회원이 먼저 메오/777777 로 바꿨으면 409 member-nickname-changed, 행 그대로·기록 0행")
  void rejectsWhenMemberChangedFirst() {
    Member a = memberA();
    setNickname(a, "메오", 777_777);

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("member-nickname-changed");
    assertThat(profileRow(a).get("nickname")).isEqualTo("메오");
    assertThat(profileRow(a).get("nickname_code")).isEqualTo(777_777L);
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 48 — 닉네임은 같고 코드만 999999 로 다르면 409")
  void rejectsWhenOnlyCodeDiffers() {
    Member a = memberA();
    setNickname(a, A_NICKNAME, 999_999);

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("member-nickname-changed");
  }

  @Test
  @DisplayName("케이스 49 — 메오로 바꿨다가 길동01012345678/555555 로 되돌린 뒤의 B 는 409")
  void rejectsRevertedNickname() {
    Member a = memberA();
    setNickname(a, "메오", 111_111);
    setNickname(a, A_NICKNAME, 555_555);

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(409);
    assertThat(reply.type()).isEqualTo("member-nickname-changed");
  }

  @Test
  @DisplayName("케이스 50 — 같은 B 를 연속 두 번: 200 · 409, 변경 행 1개")
  void isNotIdempotent() {
    Member a = memberA();

    Reply first = change(a.uidText(), bodyB());
    Reply second = change(a.uidText(), bodyB());

    assertThat(first.status()).isEqualTo(200);
    assertThat(second.status()).isEqualTo(409);
    assertThat(second.type()).isEqualTo("member-nickname-changed");
    assertThat(auditCount("users.nickname_change")).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 52 — 탈퇴한 A 에 형식 위반(아리스 왕자)이면 형식 위반 400 이 먼저다")
  void formatViolationBeatsWithdrawn() {
    Member a = memberA();
    withdraw(a);

    Reply reply = change(a.uidText(), bodyB("아리스 왕자", "사유"));

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.type()).isEqualTo("nickname-invalid-format");
  }

  private static LocalDate localDate(Object value) {
    if (value instanceof Date date) {
      return date.toLocalDate();
    }
    if (value instanceof LocalDate localDate) {
      return localDate;
    }
    throw new AssertionError("not a date: " + value);
  }
}
