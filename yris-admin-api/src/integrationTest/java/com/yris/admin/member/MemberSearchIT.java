package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 목록·검색을 실제 core 스키마 위에서 돌린다(SPEC-FDH-294-admin-be §2 목록·검색, 케이스 1~11).
 *
 * <p>HTTP 로 두드리는 것은 응답 모양이 계약이기 때문이다 — 항목 키 넷, 0 채움 코드 문자열, 공용 페이지 봉투.
 */
class MemberSearchIT extends MemberIntegrationTest {

  private static final Instant OCT_01 = Instant.parse("2026-10-01T03:00:00Z");
  private static final Instant OCT_02 = Instant.parse("2026-10-02T03:00:00Z");
  private static final Instant OCT_03 = Instant.parse("2026-10-03T03:00:00Z");

  @Test
  @DisplayName("케이스 1 — 활성 3명·탈퇴 1명에 본문 {}: 가입 역순 3건, page 1·size 20·totalCount 3, 항목 키 넷, 코드 0 채움")
  void listsActiveMembersNewestFirst() {
    insertMember(MemberSpec.of("하나", 52_781, OCT_01));
    insertMember(MemberSpec.of("둘", 184_233, OCT_02));
    insertMember(MemberSpec.of("셋", 7, OCT_03));
    withdraw(insertMember(MemberSpec.of("탈퇴", 1, OCT_03.plusSeconds(60))));

    Reply reply = search("{}");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(keysOf(reply.json()))
        .containsExactlyInAnyOrder("items", "page", "size", "totalCount");
    assertThat(reply.json().path("page").asInt()).isEqualTo(1);
    assertThat(reply.json().path("size").asInt()).isEqualTo(20);
    assertThat(reply.json().path("totalCount").asLong()).isEqualTo(3);
    assertThat(texts(reply, "nickname")).containsExactly("셋", "둘", "하나");
    assertThat(texts(reply, "nicknameCode")).containsExactly("000007", "184233", "052781");
    for (JsonNode item : reply.json().path("items")) {
      assertThat(keysOf(item))
          .containsExactlyInAnyOrder("uid", "nickname", "nicknameCode", "joinedAt");
      assertThat(item.path("nicknameCode").isString()).isTrue();
    }
    assertThat(reply.json().path("items").get(2).path("joinedAt").asString())
        .isEqualTo("2026-10-01T03:00:00Z");
  }

  @Test
  @DisplayName("케이스 2 — 45명에서 page 3·size 20 은 5건, page 4 는 빈 items 와 totalCount 45")
  void pagesThroughMembers() {
    for (int i = 0; i < 45; i++) {
      insertMember(MemberSpec.of("회원" + i, i, OCT_01.plusSeconds(i)));
    }

    Reply third = search("{\"page\":3,\"size\":20}");
    Reply fourth = search("{\"page\":4,\"size\":20}");

    assertThat(third.json().path("items").size()).isEqualTo(5);
    assertThat(third.json().path("totalCount").asLong()).isEqualTo(45);
    assertThat(fourth.status()).isEqualTo(200);
    assertThat(fourth.json().path("items").size()).isZero();
    assertThat(fourth.json().path("totalCount").asLong()).isEqualTo(45);
  }

  @Test
  @DisplayName("케이스 3 — 가입 시각이 같으면 내부 id 가 큰 쪽(9)이 먼저다")
  void breaksTiesByIdDescending() {
    Member five = insertMember(MemberSpec.of("다섯", 5, OCT_01).withId(5));
    Member nine = insertMember(MemberSpec.of("아홉", 9, OCT_01).withId(9));

    assertThat(texts(search("{}"), "uid")).containsExactly(nine.uidText(), five.uidText());
  }

  @Test
  @DisplayName("케이스 4 — 닉네임 부분 일치는 대소문자를 가리지 않는다(아리 / aris / ARIS)")
  void matchesNicknameCaseInsensitively() {
    seedArisFamily();

    assertThat(texts(search("{\"q\":\"아리\"}"), "nickname")).containsExactly("아리스Aris", "아리스");
    assertThat(texts(search("{\"q\":\"aris\"}"), "nickname")).containsExactly("아리스Aris");
    assertThat(texts(search("{\"q\":\"ARIS\"}"), "nickname")).containsExactly("아리스Aris");
  }

  @Test
  @DisplayName("케이스 5 — _ · % · \\ 는 글자 그대로 비교해 셋 다 0건이다")
  void treatsWildcardsLiterally() {
    seedArisFamily();

    for (String body : List.of("{\"q\":\"_\"}", "{\"q\":\"%\"}", "{\"q\":\"\\\\\"}")) {
      Reply reply = search(body);
      assertThat(reply.status()).as(body).isEqualTo(200);
      assertThat(reply.json().path("totalCount").asLong()).as(body).isZero();
    }
  }

  @Test
  @DisplayName("케이스 6 — 이메일은 현재 행 소문자 정확 일치, 앞뒤 공백은 지운다")
  void matchesCurrentEmailExactly() {
    insertMember(MemberSpec.of("메일", 1, OCT_01).withEmail("yris.user@gmail.com"));
    insertMember(MemberSpec.of("다른", 2, OCT_02));

    assertThat(emailSearch("YRIS.user@gmail.com").json().path("totalCount").asLong()).isEqualTo(1);
    assertThat(emailSearch("yris.user").json().path("totalCount").asLong()).isZero();
    assertThat(emailSearch(" yris.user@gmail.com ").json().path("totalCount").asLong())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 7 — 바뀌기 전 이메일로는 찾지 않는다")
  void ignoresReplacedEmail() {
    Member member = insertMember(MemberSpec.of("메일", 1, OCT_01).withEmail("new@gmail.com"));
    insertReplacedEmail(member, "old@gmail.com");

    assertThat(emailSearch("old@gmail.com").json().path("totalCount").asLong()).isZero();
    assertThat(emailSearch("new@gmail.com").json().path("totalCount").asLong()).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 8 — uid 는 정식 표기만 찾고, 아니면 저장소를 읽지 않고 0건(200)이다")
  void matchesCanonicalUidOnly() {
    UUID uid = UUID.fromString("01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07");
    insertMember(MemberSpec.of("식별", 1, OCT_01).withUid(uid));
    insertMember(MemberSpec.of("다른", 2, OCT_02));

    assertThat(uidSearch(uid.toString()).json().path("totalCount").asLong()).isEqualTo(1);
    assertThat(uidSearch(uid.toString().toUpperCase()).json().path("totalCount").asLong())
        .isEqualTo(1);
    org.mockito.Mockito.clearInvocations(memberRepository);

    for (String q : List.of("01999a4e", "not-a-uuid")) {
      Reply reply = uidSearch(q);
      assertThat(reply.status()).as(q).isEqualTo(200);
      assertThat(reply.json().path("items").size()).as(q).isZero();
      assertThat(reply.json().path("totalCount").asLong()).as(q).isZero();
    }
    then(memberRepository).shouldHaveNoInteractions();
  }

  @Test
  @DisplayName("케이스 9 — 탈퇴 회원은 닉네임·이메일·uid 어느 것으로도 나오지 않는다")
  void excludesWithdrawnMembers() {
    Member gone = insertMember(MemberSpec.of("떠난회원", 1, OCT_01).withEmail("gone@gmail.com"));
    withdraw(gone);

    assertThat(search("{\"q\":\"떠난\"}").json().path("totalCount").asLong()).isZero();
    assertThat(emailSearch("gone@gmail.com").json().path("totalCount").asLong()).isZero();
    assertThat(uidSearch(gone.uidText()).json().path("totalCount").asLong()).isZero();
  }

  @Test
  @DisplayName("케이스 10 — q \"\"·\"  \"·null·{by:email,q:\"\"} 는 모두 본문 {} 와 같다")
  void treatsBlankQueryAsNoFilter() {
    seedArisFamily();
    String all = search("{}").json().toString();

    for (String body :
        List.of(
            "{\"q\":\"\"}", "{\"q\":\"  \"}", "{\"q\":null}", "{\"by\":\"email\",\"q\":\"\"}")) {
      assertThat(search(body).json().toString()).as(body).isEqualTo(all);
    }
  }

  @Test
  @DisplayName("케이스 11 — 없는 닉네임은 200 · 빈 items · totalCount 0")
  void answersEmptyForUnknownNickname() {
    seedArisFamily();

    Reply reply = search("{\"q\":\"없는이름\"}");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("items").size()).isZero();
    assertThat(reply.json().path("totalCount").asLong()).isZero();
  }

  @Test
  @DisplayName("본문 위반은 400 invalid-request 이고 detail 에 칸 이름만 있다")
  void rejectsInvalidBody() {
    Reply reply = search("{\"by\":\"phone\",\"q\":\"yris.user@gmail.com\"}");

    assertThat(reply.status()).isEqualTo(400);
    assertThat(reply.type()).isEqualTo("invalid-request");
    assertThat(reply.raw()).doesNotContain("yris.user");
  }

  /** 케이스 4·5·10·11 의 세 회원 — 아리스(10-01)·아리스Aris(10-02)·Bob(10-03). */
  private void seedArisFamily() {
    insertMember(MemberSpec.of("아리스", 1, OCT_01));
    insertMember(MemberSpec.of("아리스Aris", 2, OCT_02));
    insertMember(MemberSpec.of("Bob", 3, OCT_03));
  }

  private Reply emailSearch(String q) {
    return search("{\"by\":\"email\",\"q\":\"%s\"}".formatted(q));
  }

  private Reply uidSearch(String q) {
    return search("{\"by\":\"uid\",\"q\":\"%s\"}".formatted(q));
  }

  private static List<String> texts(Reply reply, String field) {
    List<String> values = new ArrayList<>();
    reply.json().path("items").forEach(item -> values.add(item.path(field).asString()));
    return values;
  }
}
