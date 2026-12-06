package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 상세와 열람 기록을 실제 두 DB 위에서 돌린다(SPEC-FDH-294-admin-be §2 상세·열람 기록, 케이스 14~18·21~23·25~27).
 *
 * <p>열람 기록은 상세 칸을 읽기 전에 커밋된다(LD-8). 그래서 기록 행 수를 응답과 함께 본다 — 404 에는 기록이 없고 상세 응답 한 번마다 한 줄이다.
 */
class MemberDetailIT extends MemberIntegrationTest {

  private static final Instant JOINED = Instant.parse("2026-09-12T03:00:00Z");

  @Test
  @DisplayName(
      "케이스 14 — 최상위 키 8개, provider GOOGLE, emailVerified true, 이 회원 변경 기록 2건(10-21 먼저)·항목 키 7개")
  void answersDetailWithOwnNicknameChanges() {
    Member member = insertMember(MemberSpec.of("아리스", 184_233, JOINED));
    Member other = insertMember(MemberSpec.of("다른", 1, JOINED));
    String first = changeDetail("길동", "000001", "아리", "000002", "첫 사유");
    String second = changeDetail("아리", "000002", "아리스", "184233", "둘째 사유");
    insertAudit(
        "admin-example2",
        "users.nickname_change",
        "users",
        member.userId(),
        member.uidText(),
        first,
        Instant.parse("2026-10-20T00:00:00Z"));
    insertAudit(
        "admin-example",
        "users.nickname_change",
        "users",
        member.userId(),
        member.uidText(),
        second,
        Instant.parse("2026-10-21T00:00:00Z"));
    insertAudit(
        "admin-example",
        "users.nickname_change",
        "users",
        other.userId(),
        other.uidText(),
        changeDetail("x", "000001", "y", "000002", "남의 것"),
        Instant.parse("2026-10-21T00:00:00Z"));
    insertAudit("admin-example", "users.view", "users", member.userId(), member.uidText(), null, NOW);
    insertAudit(
        "admin-example",
        "cowatch_title.create",
        "cowatch_title",
        member.userId(),
        "같이보기",
        "{\"title\":\"x\"}",
        Instant.parse("2026-10-22T00:00:00Z"));

    Reply reply = detail(member.uidText());

    assertThat(reply.status()).isEqualTo(200);
    JsonNode body = reply.json();
    assertThat(keysOf(body))
        .containsExactlyInAnyOrder(
            "uid",
            "nickname",
            "nicknameCode",
            "joinedAt",
            "provider",
            "email",
            "emailVerified",
            "nicknameChanges");
    assertThat(body.path("uid").asString()).isEqualTo(member.uidText());
    assertThat(body.path("nickname").asString()).isEqualTo("아리스");
    assertThat(body.path("nicknameCode").asString()).isEqualTo("184233");
    assertThat(body.path("joinedAt").asString()).isEqualTo("2026-09-12T03:00:00Z");
    assertThat(body.path("provider").asString()).isEqualTo("GOOGLE");
    assertThat(body.path("emailVerified").asBoolean()).isTrue();

    JsonNode changes = body.path("nicknameChanges");
    assertThat(changes.size()).isEqualTo(2);
    for (JsonNode change : changes) {
      assertThat(keysOf(change))
          .containsExactlyInAnyOrder(
              "actorName",
              "changedAt",
              "beforeNickname",
              "beforeNicknameCode",
              "afterNickname",
              "afterNicknameCode",
              "reason");
    }
    JsonNode latest = changes.get(0);
    assertThat(latest.path("actorName").asString()).isEqualTo("admin-example");
    assertThat(latest.path("changedAt").asString()).isEqualTo("2026-10-21T00:00:00Z");
    assertThat(latest.path("beforeNickname").asString()).isEqualTo("아리");
    assertThat(latest.path("beforeNicknameCode").asString()).isEqualTo("000002");
    assertThat(latest.path("afterNickname").asString()).isEqualTo("아리스");
    assertThat(latest.path("afterNicknameCode").asString()).isEqualTo("184233");
    assertThat(latest.path("reason").asString()).isEqualTo("둘째 사유");
    JsonNode earlier = changes.get(1);
    assertThat(earlier.path("actorName").asString()).isEqualTo("admin-example2");
    assertThat(earlier.path("beforeNickname").asString()).isEqualTo("길동");
    assertThat(earlier.path("afterNicknameCode").asString()).isEqualTo("000002");
    assertThat(earlier.path("reason").asString()).isEqualTo("첫 사유");
  }

  @Test
  @DisplayName("케이스 15 — 이름·생년월일·성별·국가는 응답 어디에도 없다")
  void hidesUnlistedFields() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED).withName("홍길동"));

    String raw = detail(member.uidText()).raw();

    assertThat(raw)
        .doesNotContain("홍길동")
        .doesNotContain("2000-01-01")
        .doesNotContain("birthDate")
        .doesNotContain("gender")
        .doesNotContain("country")
        .doesNotContain("\"name\"");
  }

  @Test
  @DisplayName("케이스 16 — 이메일은 현재 행이다")
  void showsCurrentEmail() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED).withEmail("new@gmail.com"));
    insertReplacedEmail(member, "old@gmail.com");

    assertThat(detail(member.uidText()).json().path("email").asString()).isEqualTo("new@gmail.com");
  }

  @Test
  @DisplayName("케이스 17 — 열람 1행: users.view · users · users.id · uid 소문자 · admin-example · detail NULL")
  void recordsOneViewRow() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED));

    assertThat(detail(member.uidText().toUpperCase()).status()).isEqualTo(200);

    List<Map<String, Object>> rows = memberAuditRows();
    assertThat(rows).hasSize(1);
    Map<String, Object> row = rows.getFirst();
    assertThat(row.get("action")).isEqualTo("users.view");
    assertThat(row.get("target_type")).isEqualTo("users");
    assertThat(row.get("target_id")).isEqualTo(member.userId());
    assertThat(row.get("target_label")).isEqualTo(member.uidText());
    assertThat(row.get("actor_name")).isEqualTo("admin-example");
    assertThat(row.get("detail")).isNull();
  }

  @Test
  @DisplayName("케이스 18 — 같은 상세를 두 번 열면 열람 행이 둘이다")
  void recordsEveryView() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED));

    detail(member.uidText());
    detail(member.uidText());

    assertThat(auditCount("users.view")).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 21 — 없는 정식 uid 는 404 member-not-found, 기록 0행")
  void answersNotFoundForUnknownUid() {
    Reply reply = detail(UUID.randomUUID().toString());

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.type()).isEqualTo("member-not-found");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 22 — abc · 01999a4e 는 404 member-not-found, 기록 0행")
  void answersNotFoundForMalformedUid() {
    for (String uid : List.of("abc", "01999a4e")) {
      Reply reply = detail(uid);
      assertThat(reply.status()).as(uid).isEqualTo(404);
      assertThat(reply.type()).as(uid).isEqualTo("member-not-found");
    }
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 23 — 탈퇴 회원은 404 member-withdrawn, 기록 0행")
  void answersWithdrawn() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED));
    withdraw(member);

    Reply reply = detail(member.uidText());

    assertThat(reply.status()).isEqualTo(404);
    assertThat(reply.type()).isEqualTo("member-withdrawn");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName("케이스 25 — 활성 회원에 현재 이메일 행이 없으면 500, 열람 행은 1개 남는다")
  void failsOnBrokenEmailInvariantAfterRecording() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED).withEmail(null));

    assertThat(detail(member.uidText()).status()).isEqualTo(500);
    assertThat(auditCount("users.view")).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 26 — 변경 기록 101건이면 100건만, 가장 오래된 1건이 빠진다")
  void capsNicknameChangesAtHundred() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED));
    Instant base = Instant.parse("2026-10-01T00:00:00Z");
    for (int i = 0; i < 101; i++) {
      insertAudit(
          "admin-example",
          "users.nickname_change",
          "users",
          member.userId(),
          member.uidText(),
          changeDetail("a", "000001", "b", "000002", "사유" + i),
          base.plusSeconds(i * 60L));
    }

    JsonNode changes = detail(member.uidText()).json().path("nicknameChanges");

    assertThat(changes.size()).isEqualTo(100);
    assertThat(changes.get(0).path("reason").asString()).isEqualTo("사유100");
    assertThat(changes.get(99).path("reason").asString()).isEqualTo("사유1");
  }

  @Test
  @DisplayName("케이스 27 — 변경 기록이 없으면 빈 배열이다")
  void answersEmptyChanges() {
    Member member = insertMember(MemberSpec.of("아리스", 1, JOINED));

    JsonNode changes = detail(member.uidText()).json().path("nicknameChanges");

    assertThat(changes.isArray()).isTrue();
    assertThat(changes.size()).isZero();
  }
}
