package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * 닉네임 검토 목록을 실제 core 표 위에서 돌린다 — 정렬·거르기 셋·비활성 제외·페이지·키 집합.
 *
 * <p>판정 행은 core-api 가 쓰는 모양 그대로 SQL 로 넣는다({@code V27__create_nickname_ai_review.sql}). 목록은 기록을 남기지
 * 않는다.
 */
class NicknameReviewListIT extends MemberIntegrationTest {

  private static final List<String> ROW_KEYS =
      List.of(
          "uid",
          "nickname",
          "nicknameCode",
          "judgedNickname",
          "inappropriate",
          "political",
          "impersonation",
          "maxScore",
          "thresholds",
          "judgedAt",
          "status",
          "reviewedAt",
          "reviewedBy",
          "reviewedVia");

  @Test
  @DisplayName("케이스 27 — 기본 목록은 미확인만, 최댓값 내림차순 → 같으면 최근 판정 순 → 같으면 나중 프로필 먼저, 봉투 page 1·size 20")
  void sortsUnreviewedByMaxScore() {
    Member low = member("낮음", 1);
    Member high = member("높음", 2);
    Member tieOld = member("같음옛", 3);
    Member tieNew = member("같음새", 4);
    Member twinA = member("쌍둥이가", 5);
    Member twinB = member("쌍둥이나", 6);
    Member reviewed = member("확인됨", 7);
    insertReview(low, "낮음", "0.1000", "0.0500", "0.0000", NOW.minusSeconds(10));
    insertReview(high, "높음", "0.0100", "0.6900", "0.3000", NOW.minusSeconds(500));
    insertReview(tieOld, "같음옛", "0.4000", "0.0000", "0.0000", NOW.minusSeconds(300));
    insertReview(tieNew, "같음새", "0.0000", "0.4000", "0.0000", NOW.minusSeconds(200));
    insertReview(twinA, "쌍둥이가", "0.2000", "0.0000", "0.0000", NOW.minusSeconds(100));
    insertReview(twinB, "쌍둥이나", "0.0000", "0.0000", "0.2000", NOW.minusSeconds(100));
    insertReview(reviewed, "확인됨", "0.6000", "0.0000", "0.0000", NOW.minusSeconds(50));
    markReviewed(reviewed, "CONFIRM", LEE, NOW.minusSeconds(40));

    Reply reply = reviews("");

    assertThat(reply.status()).isEqualTo(200);
    assertThat(keysOf(reply.json())).containsExactly("items", "page", "size", "totalCount");
    assertThat(reply.json().path("page").asInt()).isEqualTo(1);
    assertThat(reply.json().path("size").asInt()).isEqualTo(20);
    assertThat(reply.json().path("totalCount").asLong()).isEqualTo(6);
    assertThat(judgedNicknames(reply)).containsExactly("높음", "같음새", "같음옛", "쌍둥이나", "쌍둥이가", "낮음");
    assertThat(auditTotal()).isZero();
  }

  @Test
  @DisplayName(
      "케이스 28 — 한 줄은 키 14개뿐, 0 채움 코드, 점수·기준값 셋은 저장값 그대로의 숫자(0.4900·0.650), 미확인의 reviewed* 셋은 null")
  void rendersRowContract() {
    Member a = insertMember(MemberSpec.of("아리스", 123, NOW.minusSeconds(86_400)));
    insertReview(a, "아리스", "0.4900", "0.0000", "0.0200", NOW.minusSeconds(3_600));

    Reply reply = reviews("status=UNREVIEWED&page=1&size=50");
    JsonNode row = reply.json().path("items").get(0);

    assertThat(keysOf(row)).containsExactlyElementsOf(ROW_KEYS);
    assertThat(keysOf(row.path("thresholds")))
        .containsExactly("inappropriate", "political", "impersonation");
    // 자릿수는 응답 원문으로 본다 — 트리로 읽으면 0.4900 과 0.49 가 같은 수가 된다.
    assertThat(reply.raw())
        .contains(
            "\"inappropriate\":0.4900,\"political\":0.0000,\"impersonation\":0.0200,"
                + "\"maxScore\":0.4900,")
        .contains(
            "\"thresholds\":{\"inappropriate\":0.650,\"political\":0.300,"
                + "\"impersonation\":0.800}");
    assertThat(row.path("uid").asString()).isEqualTo(a.uidText());
    assertThat(row.path("nickname").asString()).isEqualTo("아리스");
    assertThat(row.path("nicknameCode").asString()).isEqualTo("000123");
    assertThat(row.path("judgedNickname").asString()).isEqualTo("아리스");
    assertThat(row.path("inappropriate").isNumber()).isTrue();
    assertThat(row.path("inappropriate").decimalValue()).isEqualByComparingTo("0.49");
    assertThat(row.path("political").decimalValue()).isEqualByComparingTo("0");
    assertThat(row.path("impersonation").decimalValue()).isEqualByComparingTo("0.02");
    assertThat(row.path("maxScore").decimalValue()).isEqualByComparingTo("0.49");
    assertThat(instantOf(row.path("judgedAt"))).isEqualTo(NOW.minusSeconds(3_600));
    assertThat(row.path("status").asString()).isEqualTo("UNREVIEWED");
    assertThat(row.path("reviewedAt").isNull()).isTrue();
    assertThat(row.path("reviewedBy").isNull()).isTrue();
    assertThat(row.path("reviewedVia").isNull()).isTrue();
  }

  @Test
  @DisplayName("케이스 29 — 점수는 반올림하지 않는다, 0.4999 는 0.4999 로 나간다")
  void keepsScorePrecision() {
    Member a = member("정밀", 1);
    insertReview(a, "정밀", "0.4999", "0.0001", "0.6999", NOW);

    JsonNode row = reviews("").json().path("items").get(0);

    assertThat(row.path("inappropriate").decimalValue()).isEqualByComparingTo("0.4999");
    assertThat(row.path("political").decimalValue()).isEqualByComparingTo("0.0001");
    assertThat(row.path("maxScore").decimalValue()).isEqualByComparingTo(new BigDecimal("0.6999"));
  }

  @Test
  @DisplayName("케이스 30 — REVIEWED 는 확인됨만(reviewed* 채워짐), ALL 은 둘 다 같은 정렬로, 앞뒤 공백 ALL 도 ALL 과 같다")
  void filtersByStatus() {
    Member open = member("미확인", 1);
    Member done = member("확인", 2);
    insertReview(open, "미확인", "0.3000", "0.0000", "0.0000", NOW.minusSeconds(10));
    insertReview(done, "확인", "0.5000", "0.0000", "0.0000", NOW.minusSeconds(10));
    markReviewed(done, "NICKNAME_CHANGE", LEE, NOW.minusSeconds(5));

    Reply reviewed = reviews("status=REVIEWED");
    Reply all = reviews("status=ALL");

    assertThat(judgedNicknames(reviewed)).containsExactly("확인");
    JsonNode row = reviewed.json().path("items").get(0);
    assertThat(row.path("status").asString()).isEqualTo("REVIEWED");
    assertThat(row.path("reviewedBy").asString()).isEqualTo(LEE);
    assertThat(row.path("reviewedVia").asString()).isEqualTo("NICKNAME_CHANGE");
    assertThat(instantOf(row.path("reviewedAt"))).isEqualTo(NOW.minusSeconds(5));
    assertThat(judgedNicknames(all)).containsExactly("확인", "미확인");
    assertThat(all.json().path("totalCount").asLong()).isEqualTo(2);
    assertThat(reviews("status=%20ALL%20").json()).isEqualTo(all.json());
  }

  @Test
  @DisplayName("케이스 31 — 탈퇴 회원의 행은 어느 거르기에도 없고 건수에도 들지 않는다, 행 없는 회원도 없다")
  void excludesWithdrawnMembers() {
    Member active = member("활성", 1);
    Member gone = member("탈퇴", 2);
    member("판정없음", 3);
    insertReview(active, "활성", "0.1000", "0.0000", "0.0000", NOW);
    insertReview(gone, "탈퇴", "0.9000", "0.0000", "0.0000", NOW);
    withdraw(gone);

    for (String query : List.of("", "status=ALL")) {
      Reply reply = reviews(query);
      assertThat(judgedNicknames(reply)).as(query).containsExactly("활성");
      assertThat(reply.json().path("totalCount").asLong()).as(query).isEqualTo(1);
    }
  }

  @Test
  @DisplayName("케이스 32 — 5건 size 2: 3페이지 1건, 4페이지 빈 목록과 실제 건수")
  void pagesThroughRows() {
    for (int i = 0; i < 5; i++) {
      Member m = member("회원" + i, i + 1);
      insertReview(m, "회원" + i, "0.%d000".formatted(i), "0.0000", "0.0000", NOW);
    }

    Reply third = reviews("page=3&size=2");
    Reply fourth = reviews("page=4&size=2");

    assertThat(judgedNicknames(third)).containsExactly("회원0");
    assertThat(third.json().path("page").asInt()).isEqualTo(3);
    assertThat(third.json().path("size").asInt()).isEqualTo(2);
    assertThat(third.json().path("totalCount").asLong()).isEqualTo(5);
    assertThat(fourth.json().path("items").isEmpty()).isTrue();
    assertThat(fourth.json().path("totalCount").asLong()).isEqualTo(5);
  }

  @Test
  @DisplayName("케이스 34 — 어드민이 닉네임을 바꾼 회원은 nickname 이 지금 값, judgedNickname 이 점수 닉네임")
  void showsCurrentAndJudgedNicknames() {
    Member a = memberA();
    insertReview(a, A_NICKNAME, "0.6000", "0.0000", "0.0000", NOW.minusSeconds(3_600));
    assertThat(change(a.uidText(), bodyB()).status()).isEqualTo(200);

    JsonNode row = reviews("status=REVIEWED").json().path("items").get(0);

    assertThat(row.path("nickname").asString()).isEqualTo("아리스");
    assertThat(row.path("judgedNickname").asString()).isEqualTo(A_NICKNAME);
    assertThat(row.path("nicknameCode").asString())
        .isEqualTo("%06d".formatted((Long) profileRow(a).get("nickname_code")));
  }

  @Test
  @DisplayName("케이스 35 — status·page·size 가 어긋나면 400 invalid-query, detail 은 그 파라미터, 감사 없음")
  void rejectsBadParameters() {
    Member a = member("아리스", 1);
    insertReview(a, "아리스", "0.4900", "0.0000", "0.0200", NOW);
    Map<String, String> queries = new LinkedHashMap<>();
    queries.put("status=unreviewed", "status");
    queries.put("status=X", "status");
    queries.put("page=0", "page");
    queries.put("page=a", "page");
    queries.put("size=0", "size");
    queries.put("size=101", "size");
    queries.put("size=a", "size");

    queries.forEach(
        (query, parameter) -> {
          Reply reply = reviews(query);
          assertThat(reply.status()).as(query).isEqualTo(400);
          assertThat(reply.type()).as(query).isEqualTo("invalid-query");
          assertThat(reply.json().path("detail").asString())
              .as(query)
              .isEqualTo(parameter + " is invalid");
        });
    assertThat(auditTotal()).isZero();
  }

  private Member member(String nickname, long code) {
    return insertMember(MemberSpec.of(nickname, code, NOW.minusSeconds(86_400)));
  }

  private static List<String> judgedNicknames(Reply reply) {
    List<String> names = new ArrayList<>();
    reply.json().path("items").forEach(item -> names.add(item.path("judgedNickname").asString()));
    return names;
  }

  private static Instant instantOf(JsonNode node) {
    return Instant.parse(node.asString());
  }
}
