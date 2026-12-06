package com.yris.admin.chatbot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 턴 목록 — 넘김·필터·기간·파라미터 검사(SPEC-FDH-356-admin-api 케이스 1~7·10). */
class ChatbotTurnListIT extends ChatbotIntegrationTest {

  private static final Instant BASE = Instant.parse("2026-10-25T03:00:00Z");

  @Test
  @DisplayName("케이스 1 — 턴 120개: 첫 묶음 50개 최신순, 셋째 묶음 20개에 nextCursor null, 겹침·빠짐 없음")
  void pagesThroughTurns() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, BASE, BASE);
    for (int i = 0; i < 120; i++) {
      turn(conversation, BASE.plusSeconds(i), "질문 " + i, "answered");
    }

    Reply first = get("/v1/chatbot/turns");
    assertThat(first.status()).isEqualTo(200);
    assertThat(first.ids("turnId")).containsExactlyElementsOf(range(120, 71)).hasSize(50);
    assertThat(first.json().path("nextCursor").asString()).isEqualTo("71");

    Reply second = get("/v1/chatbot/turns?cursor=71");
    assertThat(second.ids("turnId")).containsExactlyElementsOf(range(70, 21));
    String cursor = second.json().path("nextCursor").asString();

    Reply third = get("/v1/chatbot/turns?cursor=" + cursor);
    assertThat(third.ids("turnId")).hasSize(20).containsExactlyElementsOf(range(20, 1));
    assertThat(third.json().path("nextCursor").isNull()).isTrue();

    List<String> all = new ArrayList<>(first.ids("turnId"));
    all.addAll(second.ids("turnId"));
    all.addAll(third.ids("turnId"));
    assertThat(new HashSet<>(all)).hasSize(120);
  }

  @Test
  @DisplayName("케이스 2 — 작품 21 턴 3개·63 턴 2개, animeId=21 → 3개, animeTitle 「리제로」")
  void filtersByAnime() {
    UUID rezero = memberConversation(UUID.randomUUID(), REZERO, BASE, BASE);
    UUID other = memberConversation(UUID.randomUUID(), OTHER_ANIME, BASE, BASE);
    for (int i = 0; i < 3; i++) {
      turn(rezero, BASE.plusSeconds(i), "리제로 질문 " + i, "answered");
    }
    for (int i = 0; i < 2; i++) {
      turn(other, BASE.plusSeconds(10 + i), "다른 질문 " + i, "answered");
    }

    Reply reply = get("/v1/chatbot/turns?animeId=21");

    assertThat(reply.json().path("items")).hasSize(3);
    reply
        .json()
        .path("items")
        .forEach(
            item -> {
              assertThat(item.path("animeId").asLong()).isEqualTo(REZERO);
              assertThat(item.path("animeTitle").asString()).isEqualTo("리제로");
            });
  }

  @Test
  @DisplayName("케이스 3 — 회원 A 턴 3개·방문자 V 턴 1개: ownerId=A → 3개 member, ownerId=V → 1개 visitor")
  void filtersByOwner() {
    UUID member = UUID.randomUUID();
    UUID visitor = UUID.randomUUID();
    UUID memberConversation = memberConversation(member, REZERO, BASE, BASE);
    UUID visitorConversation = visitorConversation(visitor, REZERO, BASE, BASE);
    for (int i = 0; i < 3; i++) {
      turn(memberConversation, BASE.plusSeconds(i), "회원 질문 " + i, "answered");
    }
    turn(visitorConversation, BASE.plusSeconds(5), "방문자 질문", "answered");
    // 다른 사람 턴 — 걸러져야 한다.
    turn(
        memberConversation(UUID.randomUUID(), REZERO, BASE, BASE),
        BASE.plusSeconds(6),
        "남",
        "answered");

    Reply byMember = get("/v1/chatbot/turns?ownerId=" + member);
    assertThat(byMember.json().path("items")).hasSize(3);
    byMember
        .json()
        .path("items")
        .forEach(
            item -> {
              assertThat(item.path("owner").path("kind").asString()).isEqualTo("member");
              assertThat(item.path("owner").path("id").asString()).isEqualTo(member.toString());
            });

    Reply byVisitor = get("/v1/chatbot/turns?ownerId=" + visitor);
    assertThat(byVisitor.json().path("items")).hasSize(1);
    JsonNode owner = byVisitor.json().path("items").get(0).path("owner");
    assertThat(owner.path("kind").asString()).isEqualTo("visitor");
    assertThat(owner.path("id").asString()).isEqualTo(visitor.toString());
    assertThat(keys(owner)).containsExactly("kind", "id");
  }

  @Test
  @DisplayName("케이스 4 — absent 턴 2개가 섞인 5개, result=absent → 2개")
  void filtersByResult() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, BASE, BASE);
    String[] results = {"answered", "absent", "refused_scope", "absent", "aborted"};
    for (int i = 0; i < results.length; i++) {
      turn(conversation, BASE.plusSeconds(i), "질문 " + i, results[i]);
    }

    Reply reply = get("/v1/chatbot/turns?result=absent");

    assertThat(reply.json().path("items")).hasSize(2);
    reply
        .json()
        .path("items")
        .forEach(item -> assertThat(item.path("result").asString()).isEqualTo("absent"));
  }

  @Test
  @DisplayName("케이스 5 — 21:44:10·21:45:30·21:46:00 턴, from=21:00 to=21:46:00(+09:00) → 앞의 둘만")
  void periodIsHalfOpen() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, BASE, BASE);
    long early = turn(conversation, kst("21:44:10"), "하나", "answered");
    long middle = turn(conversation, kst("21:45:30"), "둘", "answered");
    turn(conversation, kst("21:46:00"), "셋", "answered");

    Reply reply =
        get(
            "/v1/chatbot/turns?from="
                + encode("2026-10-25T21:00:00+09:00")
                + "&to="
                + encode("2026-10-25T21:46:00+09:00"));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.ids("turnId")).containsExactly(String.valueOf(middle), String.valueOf(early));

    // 어드민 웹이 보내는 꼴 그대로 — 초 없는 분 단위 시각, {@code +}는 {@code %2B}.
    Reply withoutSeconds =
        get("/v1/chatbot/turns?from=2026-10-25T21:00%2B09:00&to=2026-10-25T21:46%2B09:00");
    assertThat(withoutSeconds.status()).isEqualTo(200);
    assertThat(withoutSeconds.ids("turnId"))
        .containsExactly(String.valueOf(middle), String.valueOf(early));
  }

  @Test
  @DisplayName("케이스 6 — 턴 없는 1시간 → {items: [], nextCursor: null}")
  void emptyPeriodReturnsEmptyPage() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, BASE, BASE);
    turn(conversation, kst("10:00:00"), "아침", "answered");
    turn(conversation, kst("15:00:00"), "오후", "answered");

    Reply reply =
        get(
            "/v1/chatbot/turns?from="
                + encode("2026-10-25T12:00:00+09:00")
                + "&to="
                + encode("2026-10-25T13:00:00+09:00"));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("items")).isEmpty();
    assertThat(reply.json().has("nextCursor")).isTrue();
    assertThat(reply.json().path("nextCursor").isNull()).isTrue();

    // 같은 두 끝은 빈 구간이다(SPEC §3) — 위반이 아니다.
    Reply same =
        get(
            "/v1/chatbot/turns?from="
                + encode("2026-10-25T10:00:00+09:00")
                + "&to="
                + encode("2026-10-25T10:00:00+09:00"));
    assertThat(same.status()).isEqualTo(200);
    assertThat(same.json().path("items")).isEmpty();
  }

  @Test
  @DisplayName(
      "케이스 7 — cursor=abc·size=0·size=51·ownerId=7c1e2a90·from>to·result=foo 각각 400 invalid-query")
  void rejectsInvalidParameters() {
    List<String> queries =
        List.of(
            "cursor=abc",
            "size=0",
            "size=51",
            "ownerId=7c1e2a90",
            "from="
                + encode("2026-10-25T22:00:00+09:00")
                + "&to="
                + encode("2026-10-25T21:00:00+09:00"),
            "result=foo",
            // 시간대 없는 시각 · 깨진 시각 · 음수 작품 번호
            "from=2026-10-25T21:00:00",
            "from=2026-10-25T21%2B09:00",
            "to=garbage",
            "animeId=-1");
    for (String query : queries) {
      Reply reply = get("/v1/chatbot/turns?" + query);
      assertThat(reply.status()).as(query).isEqualTo(400);
      assertThat(reply.type()).as(query).isEqualTo("invalid-query");
    }
    Reply conversations = get("/v1/chatbot/conversations?cursor=abc");
    assertThat(conversations.status()).isEqualTo(400);
    assertThat(conversations.type()).isEqualTo("invalid-query");
  }

  @Test
  @DisplayName("케이스 10 — 진행 중(streaming) 턴은 목록의 result 가 null")
  void streamingTurnHasNullResult() {
    UUID conversation = memberConversation(UUID.randomUUID(), REZERO, BASE, BASE);
    turn(conversation, BASE, "끝난 질문", "answered");
    long streaming = turn(conversation, BASE.plusSeconds(1), "진행 중 질문", null);

    Reply reply = get("/v1/chatbot/turns");

    JsonNode first = reply.json().path("items").get(0);
    assertThat(first.path("turnId").asLong()).isEqualTo(streaming);
    assertThat(first.has("result")).isTrue();
    assertThat(first.path("result").isNull()).isTrue();
    assertThat(keys(first))
        .containsExactly(
            "turnId",
            "createdAt",
            "animeId",
            "animeTitle",
            "episodeCut",
            "question",
            "result",
            "owner",
            "conversationId",
            "totalTokens");
    assertThat(first.path("totalTokens").asLong()).isEqualTo(115);
  }

  /** 2026-10-25 KST 그 시각. */
  static Instant kst(String time) {
    return Instant.parse("2026-10-25T" + time + "+09:00");
  }

  private static List<String> range(long fromInclusive, long toInclusive) {
    return LongStream.rangeClosed(toInclusive, fromInclusive)
        .map(id -> fromInclusive + toInclusive - id)
        .mapToObj(String::valueOf)
        .toList();
  }

  static List<String> keys(JsonNode node) {
    List<String> keys = new ArrayList<>();
    node.propertyNames().forEach(keys::add);
    return keys;
  }
}
