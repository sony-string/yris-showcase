package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.core.repository.MemberRepository.MemberStateRow;
import com.yris.admin.member.service.MemberAuditActions;
import com.yris.admin.member.service.MemberReader;
import com.yris.admin.member.service.MemberReader.MemberState;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * 회원 화면의 시스템 계정 제외(SPEC-FDH-336-admin-be §2 회원 화면·§5.1 · ARCH-FDH-336 LD-6) — 케이스 60~65.
 *
 * <p>공통 준비: 회원 M 아리스·N 진격팬(자격 증명·이메일 있음), 시스템 계정 A 진격봇 #004213·D 지운 계정(프로필은 닉네임·코드만).
 */
class MemberSystemAccountIT extends MemberIntegrationTest {

  private static final UUID A = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d07");
  private static final UUID D = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5d0a");
  private static final UUID M = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5e01");
  private static final UUID N = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5e02");

  @Autowired MemberReader memberReader;

  private Member m;
  private Member n;

  @BeforeEach
  void prepareAccounts() {
    m = insertMember(MemberSpec.of("아리스", 52_781, NOW.minusSeconds(86_400 * 20)).withUid(M));
    n = insertMember(MemberSpec.of("진격팬", 31_337, NOW.minusSeconds(86_400 * 10)).withUid(N));
    insertSystemAccount(A, "진격봇", 4213, NOW.minusSeconds(86_400 * 5));
    insertSystemAccount(D, "지움봇", 999, NOW.minusSeconds(86_400 * 4));
    coreDb
        .sql("UPDATE users SET deleted_at = :at, updated_at = :at WHERE uid = :uid")
        .param("at", Timestamp.from(NOW.minusSeconds(3_600)))
        .param("uid", D)
        .update();
  }

  /**
   * 시스템 계정 한 벌 — {@code kind} SYSTEM, 프로필은 닉네임·코드만(SPEC-FDH-336-admin-be §4 {@code
   * insertSystemAccount}).
   */
  private void insertSystemAccount(UUID uid, String nickname, long code, Instant createdAt) {
    long userId =
        coreDb
            .sql(
                """
                INSERT INTO users (uid, name, kind, created_at, updated_at)
                VALUES (:uid, :name, 'SYSTEM', :at, :at) RETURNING id
                """)
            .param("uid", uid)
            .param("name", nickname)
            .param("at", Timestamp.from(createdAt))
            .query(Long.class)
            .single();
    coreDb
        .sql(
            """
            INSERT INTO user_profiles (user_id, nickname, nickname_code, created_at, updated_at)
            VALUES (:userId, :nickname, :code, :at, :at)
            """)
        .param("userId", userId)
        .param("nickname", nickname)
        .param("code", code)
        .param("at", Timestamp.from(createdAt))
        .update();
  }

  private static List<String> uids(Reply reply) {
    List<String> uids = new ArrayList<>();
    for (JsonNode item : reply.json().path("items")) {
      uids.add(item.path("uid").asString());
    }
    return uids;
  }

  private Map<String, Object> profileOf(UUID uid) {
    return coreDb
        .sql(
            """
            SELECT p.nickname, p.nickname_code, p.updated_at FROM user_profiles p
              JOIN users u ON u.id = p.user_id WHERE u.uid = :uid
            """)
        .param("uid", uid)
        .query()
        .singleRow();
  }

  @Test
  @DisplayName("케이스 60 — 회원 M·N, 시스템 A·D: 목록 items 는 M·N 뿐 · 전체 수 2")
  void listExcludesSystemAccounts() {
    Reply reply = search("{}");

    assertThat(reply.status()).as(reply.raw()).isEqualTo(200);
    assertThat(uids(reply)).containsExactly(N.toString(), M.toString());
    assertThat(reply.json().path("totalCount").asLong()).isEqualTo(2);
  }

  @Test
  @DisplayName("케이스 61 — 닉네임 「진격」은 N(진격팬)만, A(진격봇)는 없다 · uid A 검색은 0건")
  void searchExcludesSystemAccounts() {
    Reply byNickname = search("{\"q\":\"진격\"}");
    Reply byUid = search("{\"by\":\"uid\",\"q\":\"%s\"}".formatted(A));

    assertThat(uids(byNickname)).containsExactly(N.toString());
    assertThat(byNickname.json().path("totalCount").asLong()).isEqualTo(1);
    assertThat(byUid.status()).as(byUid.raw()).isEqualTo(200);
    assertThat(uids(byUid)).isEmpty();
    assertThat(byUid.json().path("totalCount").asLong()).isZero();
  }

  @Test
  @DisplayName("케이스 62 — 상세 A·D: 둘 다 404 member-not-found · users.view 기록 0행")
  void detailHidesSystemAccounts() {
    for (UUID uid : new UUID[] {A, D}) {
      Reply reply = detail(uid.toString());

      assertThat(reply.status()).as(uid.toString()).isEqualTo(404);
      assertThat(reply.type()).isEqualTo("member-not-found");
    }
    assertThat(auditCount(MemberAuditActions.ACTION_VIEW)).isZero();
  }

  @Test
  @DisplayName("케이스 63 — 닉네임 변경 A·D(기대값 맞춤): 둘 다 404 member-not-found · 프로필 그대로 · 기록 0행")
  void nicknameChangeHidesSystemAccounts() {
    Object[][] targets = {{A, "진격봇", "004213"}, {D, "지움봇", "000999"}};
    for (Object[] target : targets) {
      UUID uid = (UUID) target[0];
      Map<String, Object> before = profileOf(uid);
      String body =
          """
          {"nickname":"새이름봇","reason":"봇 이름 정리","expectedNickname":"%s","expectedNicknameCode":"%s"}
          """
              .formatted(target[1], target[2]);

      Reply reply = change(uid.toString(), body);

      assertThat(reply.status()).as("%s %s", uid, reply.raw()).isEqualTo(404);
      assertThat(reply.type()).isEqualTo("member-not-found");
      assertThat(profileOf(uid)).isEqualTo(before);
    }
    assertThat(memberAuditRows()).isEmpty();
  }

  @Test
  @DisplayName("케이스 64 — 회원은 그대로: M 상세 200 · M 닉네임 변경 200 · 탈퇴 회원 상세 404 member-withdrawn")
  void membersUnchanged() {
    Reply detail = detail(m.uidText());
    Reply changed =
        change(
            m.uidText(),
            """
            {"nickname":"메오","reason":"전화번호 포함","expectedNickname":"아리스","expectedNicknameCode":"052781"}
            """);
    withdraw(n);
    Reply withdrawn = detail(n.uidText());

    assertThat(detail.status()).as(detail.raw()).isEqualTo(200);
    assertThat(changed.status()).as(changed.raw()).isEqualTo(200);
    assertThat(withdrawn.status()).isEqualTo(404);
    assertThat(withdrawn.type()).isEqualTo("member-withdrawn");
  }

  @Test
  @DisplayName(
      "케이스 65 — 공유 조회 findState·lockStateByUid 는 A 를 돌려준다 · kind SYSTEM · MemberState.system true")
  void sharedLookupsIncludeSystemAccounts() {
    Optional<MemberState> state = memberReader.findState(A);

    assertThat(state).isPresent();
    assertThat(state.get().system()).isTrue();
    assertThat(state.get().withdrawn()).isFalse();
    assertThat(memberReader.findState(M)).get().extracting(MemberState::system).isEqualTo(false);

    MemberStateRow locked =
        new TransactionTemplate(coreTransactionManager)
            .execute(status -> memberRepository.lockStateByUid(A).orElseThrow());
    assertThat(locked.getKind()).isEqualTo("SYSTEM");
    assertThat(locked.getDeletedAt()).isNull();
    assertThat(memberRepository.findStateByUid(A).orElseThrow().getKind()).isEqualTo("SYSTEM");
  }
}
