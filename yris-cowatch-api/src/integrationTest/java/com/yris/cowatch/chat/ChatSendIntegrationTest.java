package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;

import com.yris.cowatch.chat.service.ChatSendService;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.NullNode;

/** 채팅 전송. 이용 사건의 출처 판정(web)을 보려고 CORS 목록을 운영 웹 주소로 둔다 — 이 클래스의 요청은 그 밖에 Origin을 싣지 않는다. */
@TestPropertySource(properties = "yris.cors.allowed-origins=https://yris.live")
class ChatSendIntegrationTest extends ChatIntegrationTestSupport {

  @MockitoSpyBean DisplayNameResolver displayNames;

  @Nested
  @DisplayName("정상 전송")
  class Delivery {

    @Test
    @DisplayName("방 사람들이 원소 하나를 받고 테이블에 한 건 저장된다")
    void deliversAndStores() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);
      Client u2 = connect(U2).subscribeChat(R1);

      u1.sendText(R1, "abcd1234", "안녕");

      for (Client receiver : List.of(u1, u2)) {
        JsonNode element = receiver.nextChat();
        assertThat(element).isNotNull();
        assertThat(element.get("i").asString()).matches("^m_[0-9a-f]{32}$");
        assertThat(element.get("u").asString()).isEqualTo(U1.toString());
        assertThat(element.get("n").asString()).isEqualTo("민우");
        assertThat(element.get("k").asString()).isEqualTo("001233");
        assertThat(element.get("b").asString()).isEqualTo("안녕");
        assertThat(element.get("c").asString()).isEqualTo("abcd1234");
        assertThat(element.get("f")).isNull();
      }
      assertThat(items(R1)).hasSize(1);
    }

    @Test
    @DisplayName("한 사람의 두 기기 모두 같은 메시지를 받는다(보낸 기기 포함)")
    void deliversToEveryDevice() throws Exception {
      Client phone = connect(U3).subscribeChat(R1);
      Client laptop = connect(U3).subscribeChat(R1);

      phone.sendText(R1, "dev1dev1", "두 기기");

      String sent = phone.nextChat().get("i").asString();
      assertThat(laptop.nextChat().get("i").asString()).isEqualTo(sent);
    }

    @Test
    @DisplayName("본문에 끼운 작성자·messageId는 무시하고 연결의 사용자와 서버 발급 번호를 쓴다")
    void ignoresSpoofedFields() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.send(
          R1,
          "spoof123",
          "{\"text\":\"hi\",\"userId\":\""
              + U2
              + "\",\"messageId\":\"m_00000000000000000000000000000000\"}");

      JsonNode element = u1.nextChat();
      assertThat(element.get("u").asString()).isEqualTo(U1.toString());
      assertThat(element.get("i").asString()).isNotEqualTo("m_00000000000000000000000000000000");
      assertThat(items(R1).getFirst().get("userId").s()).isEqualTo(U1.toString());
    }

    @Test
    @DisplayName("저장 항목에는 방·messageId·작성자·본문·요청 ID·처리 상태·만료 시각·동기화 시점(회차·재생 위치)만 있고 IP는 없다")
    void storesNoIp() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "noip1234", "기록");
      u1.nextChat();

      Map<String, AttributeValue> item = items(R1).getFirst();
      assertThat(item.keySet())
          .containsExactlyInAnyOrder(
              "roomId",
              "messageId",
              "userId",
              "text",
              "requestId",
              "moderation",
              "expiresAt",
              "cowatchEpisodeId",
              "positionMs");
      // 스텁의 R1은 A1 5화 734.12초에서 일시정지해 있다(FixedSyncStateProvider).
      assertThat(item.get("cowatchEpisodeId").n())
          .isEqualTo(Long.toString(StubFixtures.A1_EPISODES.get(4)));
      assertThat(item.get("positionMs").n()).isEqualTo("734120");
    }
  }

  @Nested
  @DisplayName("같은 요청 ID로 재전송")
  class Resend {

    @Test
    @DisplayName("세 번 보내도 한 건만 저장되고 방송은 모두 같은 messageId다")
    void storesOnce() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      for (int n = 0; n < 3; n++) {
        u1.sendText(R1, "same1234", "한 번만");
      }

      String first = u1.nextChat().get("i").asString();
      assertThat(u1.nextChat().get("i").asString()).isEqualTo(first);
      assertThat(u1.nextChat().get("i").asString()).isEqualTo(first);
      assertThat(items(R1)).hasSize(1);
    }

    @Test
    @DisplayName("본문이 달라도 먼저 저장된 본문으로 방송한다")
    void keepsFirstText() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "edit1234", "처음");
      assertThat(u1.nextChat().get("b").asString()).isEqualTo("처음");
      u1.sendText(R1, "edit1234", "나중");

      assertThat(u1.nextChat().get("b").asString()).isEqualTo("처음");
      assertThat(items(R1)).hasSize(1);
    }

    @Test
    @DisplayName("재전송 확인 키가 사라진 뒤의 재전송은 새 항목이 된다")
    void storesAgainAfterKeyExpires() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "late1234", "늦은 재전송");
      String first = u1.nextChat().get("i").asString();
      redis.delete(idempotencyKey(R1, U1, "late1234"));
      u1.sendText(R1, "late1234", "늦은 재전송");

      assertThat(u1.nextChat().get("i").asString()).isNotEqualTo(first);
      assertThat(items(R1)).hasSize(2);
    }
  }

  @Nested
  @DisplayName("잘못된 요청")
  class Invalid {

    @Test
    @DisplayName("요청 ID가 없으면 chat-invalid-request로 거부하고 아무것도 남기지 않는다")
    void rejectsMissingRequestId() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, null, "안녕");

      JsonNode error = u1.nextError();
      assertThat(error.get("type").asString()).isEqualTo("chat-invalid-request");
      assertThat(error.get("status").asInt()).isEqualTo(400);
      assertThat(error.get("requestId")).isEqualTo(NullNode.getInstance());
      assertNothingLeft(u1);
    }

    @ParameterizedTest(name = "요청 ID {0}")
    @ValueSource(strings = {"ab", "가나다라마바사아", "abcdefghijabcdefghijabcdefghijabcdefg"})
    @DisplayName("요청 ID 형식이 틀리면 chat-invalid-request로 거부한다")
    void rejectsMalformedRequestId(String requestId) throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, requestId, "안녕");

      assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-invalid-request");
      assertNothingLeft(u1);
    }

    @ParameterizedTest(name = "본문 {0}")
    @ValueSource(strings = {"hello", "{\"text\":1}", "{}"})
    @DisplayName("본문 형식이 틀리면 chat-invalid-request로 거부한다")
    void rejectsMalformedBody(String body) throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.send(R1, "body1234", body);

      JsonNode error = u1.nextError();
      assertThat(error.get("type").asString()).isEqualTo("chat-invalid-request");
      assertThat(error.get("requestId").asString()).isEqualTo("body1234");
      assertNothingLeft(u1);
    }

    @Test
    @DisplayName("공백만 보내면 chat-empty로 거부하고 저장·방송하지 않는다")
    void rejectsEmpty() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "empty123", "  \n \t ");

      JsonNode error = u1.nextError();
      assertThat(error.get("type").asString()).isEqualTo("chat-empty");
      assertThat(error.get("requestId").asString()).isEqualTo("empty123");
      assertThat(error.get("destination").asString()).isEqualTo("/app/rooms/" + R1 + "/chat");
      assertNothingLeft(u1);
    }

    @Test
    @DisplayName("201자를 보내면 chat-too-long으로 거부하고 저장·방송하지 않는다")
    void rejectsTooLong() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "long1234", "가".repeat(201));

      assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-too-long");
      assertNothingLeft(u1);
    }

    private void assertNothingLeft(Client client) throws InterruptedException {
      assertThat(client.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
      assertThat(redis.keys("cowatch:chat:*")).isEmpty();
    }
  }

  @Nested
  @DisplayName("100ms 묶음")
  class Batching {

    @Test
    @DisplayName("한 건은 0.5초 안에 도착한다")
    void deliversSingleMessageQuickly() throws Exception {
      Client receiver = connect(U2).subscribeChat(R1);
      Client sender = connect(U1).subscribeChat(R1);

      long started = System.nanoTime();
      sender.sendText(R1, "single01", "한 건");

      assertThat(receiver.nextChat().get("b").asString()).isEqualTo("한 건");
      assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(500);
    }

    @Test
    @DisplayName("연달아 보낸 5개는 5개보다 적은 프레임으로 묶여 모두 도착한다")
    void batchesBurstIntoFewerFrames() throws Exception {
      Client receiver = connect(U2).subscribeChat(R1);
      Client sender = connect(U1).subscribeChat(R1);
      // 첫 전송의 연결·클래스 준비 지연이 묶음 창을 넘기지 않게 한 건을 먼저 흘려 보낸다
      sender.sendText(R1, "warmup01", "준비");
      receiver.nextChat();
      receiver.chatFrameSizes.clear();

      for (int i = 0; i < 5; i++) {
        sender.sendText(R1, "burst00" + i, "묶음 " + i);
      }
      Set<String> texts = new HashSet<>();
      for (int i = 0; i < 5; i++) {
        texts.add(receiver.nextChat().get("b").asString());
      }

      assertThat(texts).containsExactlyInAnyOrder("묶음 0", "묶음 1", "묶음 2", "묶음 3", "묶음 4");
      assertThat(receiver.chatFrameSizes).hasSizeLessThan(5);
    }
  }

  @Nested
  @DisplayName("참여자만 전송")
  class MembersOnly {

    @Test
    @DisplayName("참여하지 않은 방에 보낸 메시지는 전달·저장되지 않는다")
    void dropsNonMember() throws Exception {
      Client member = connect(U2).subscribeChat(R2);
      Client outsider = connect(U1);

      outsider.sendText(R2, "outs1234", "끼어들기");

      assertThat(outsider.nextError().get("type").asString()).isEqualTo("not-a-member");
      assertThat(member.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R2)).isEmpty();
    }

    @Test
    @DisplayName("강퇴되면 그 방 구독을 거두고 you-were-kicked를 알리며 연결은 남고, 그 뒤 메시지는 전달·저장되지 않는다")
    void dropsAfterKick() throws Exception {
      Client host = connect(U1).subscribeChat(R1);
      Client kicked = connect(U2).subscribeChat(R1);

      assertThat(post("/stub/rooms/" + R1 + "/kick", "{\"userId\":\"" + U2 + "\"}").statusCode())
          .isEqualTo(200);
      assertThat(kicked.nextRoomNotice().get("type").asString()).isEqualTo("you-were-kicked");
      kicked.assertStaysOpen();

      kicked.sendText(R1, "kick1234", "강퇴 뒤");

      assertThat(host.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
    }
  }

  @Nested
  @DisplayName("전송 때 권한 재확인")
  class RecheckOnSend {

    @Test
    @DisplayName("구독 검사와 강퇴가 엇갈려 구독이 남은 강퇴자가 보내면 그 방 구독을 거두고(you-were-kicked, 연결 유지) 전달·저장하지 않는다")
    void revokesKickedSubscriber() throws Exception {
      Client host = connect(U1).subscribeChat(R1);
      Client kicked = connect(U2).subscribeChat(R1);
      // 참여만 지우고 구독 표는 그대로 둔다 — 구독 검사를 통과한 직후 강퇴가 처리된 결과와 같다
      markKicked(R1, U2);

      kicked.sendText(R1, "race1234", "강퇴 뒤 전송");

      assertThat(kicked.nextRoomNotice().get("type").asString()).isEqualTo("you-were-kicked");
      kicked.assertStaysOpen();
      assertThat(host.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
      assertThat(redis.keys("cowatch:chat:*")).isEmpty();
    }
  }

  @Nested
  @DisplayName("닉네임 조회가 느리거나 실패할 때")
  class SlowNickname {

    @Test
    @DisplayName("조회가 건마다 300ms 걸려도 16건이 누락 없이 닉네임과 함께 3초 안에 방송된다")
    void deliversDespiteSlowLookup() throws Exception {
      doAnswer(
              invocation -> {
                Thread.sleep(300);
                return invocation.callRealMethod();
              })
          .when(displayNames)
          .resolve(any());
      // 한 사람이 16건을 몰아 보내므로 도배 한도를 풀어 둔다
      floodLimit(1_000, 100);
      Client u1 = connect(U1).subscribeChat(R1);

      long started = System.nanoTime();
      for (int n = 0; n < 16; n++) {
        u1.sendText(R1, String.format("slow%04d", n), "느린 닉네임 " + n);
      }
      Set<String> ids = new HashSet<>();
      for (int n = 0; n < 16; n++) {
        JsonNode element = u1.nextChat();
        assertThat(element).as("element " + n).isNotNull();
        assertThat(element.get("n").asString()).isEqualTo("민우");
        ids.add(element.get("i").asString());
      }
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

      assertThat(ids).hasSize(16);
      assertThat(elapsedMs).isLessThan(3_000);
      assertThat(items(R1)).hasSize(16);
    }

    @Test
    @DisplayName("조회가 예외로 실패하면 닉네임 없이 방송하고 저장은 그대로 한다")
    void omitsNicknameWhenLookupFails() throws Exception {
      doThrow(new IllegalStateException("core blocked")).when(displayNames).resolve(any());
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "fail1234", "이름 조회 실패");

      JsonNode element = u1.nextChat();
      assertThat(element.get("n")).isNull();
      assertThat(element.get("k")).isNull();
      assertThat(element.get("b").asString()).isEqualTo("이름 조회 실패");
      assertThat(items(R1)).hasSize(1);
    }
  }

  @Nested
  @DisplayName("이용 사건")
  class UsageEvents {

    private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");
    private static final String EXTENSION = "chrome-extension://bfeeeonfknhgbggnaimejilgfcbengpn";

    private List<Map<String, Object>> lines(CapturedLogs logs, String category) {
      return logs.events().stream()
          .filter(e -> e.message().equals("cowatch." + category))
          .map(CapturedLogs.Event::keyValues)
          .toList();
    }

    @Test
    @DisplayName("번호를 실은 연결로 새 메시지를 저장하면 chat_send 한 줄 — CONNECT 때 번호·출처, IP·본문·방 칸 없음")
    void recordsChatSend() throws Exception {
      Client u1 =
          connect(
                  U1,
                  Map.of("Origin", EXTENSION, "X-Forwarded-For", "203.0.113.7"),
                  Map.of("X-Yris-Visitor-Id", VISITOR.toString()))
              .subscribeChat(R1);
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        u1.sendText(R1, "usage001", "안녕");
        assertThat(u1.nextChat()).isNotNull();

        assertThat(lines(logs, "chat_send"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("visitor_id", VISITOR.toString())
                        .containsEntry("visitor_source", "header")
                        .containsEntry("client", "extension")
                        .containsEntry("logged_in", true)
                        .doesNotContainKeys("clientIp", "text", "roomId", "userId", "requestId"));
        assertThat(logs.fullTexts()).noneMatch(t -> t.contains("203.0.113.7") || t.contains("안녕"));
      }
    }

    @Test
    @DisplayName("같은 요청 ID 재전송은 방송 2회지만 chat_send는 1이다")
    void recordsOncePerStoredMessage() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        u1.sendText(R1, "resend01", "한 번");
        u1.sendText(R1, "resend01", "한 번");
        assertThat(u1.nextChat()).isNotNull();
        assertThat(u1.nextChat()).isNotNull();

        assertThat(lines(logs, "chat_send")).hasSize(1);
      }
    }

    @Test
    @DisplayName("도배 거부·빈 본문·비참여자 전송은 chat_send가 없고 chat.flood.rejected 줄은 기존 그대로다")
    void skipsUnstored() throws Exception {
      floodLimit(10_000, 1);
      Client u1 = connect(U1).subscribeChat(R1);
      Client outsider = connect(U1);
      u1.sendText(R1, "flood001", "첫 줄");
      assertThat(u1.nextChat()).isNotNull();
      try (CapturedLogs logs = CapturedLogs.named("yris.event");
          CapturedLogs operational = CapturedLogs.of(ChatSendService.class)) {
        u1.sendText(R1, "flood002", "도배");
        assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-rate-limited");
        u1.sendText(R1, "empty001", "   ");
        assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-empty");
        outsider.sendText(R2, "outs0001", "끼어들기");
        assertThat(outsider.nextError().get("type").asString()).isEqualTo("not-a-member");
        Thread.sleep(QUIET.toMillis());

        assertThat(lines(logs, "chat_send")).isEmpty();
        assertThat(operational.events())
            .filteredOn(e -> "chat.flood.rejected".equals(e.keyValues().get("event")))
            .singleElement()
            .satisfies(
                e -> {
                  assertThat(e.loggerName()).isNotEqualTo("yris.event");
                  assertThat(e.keyValues())
                      .containsOnlyKeys("event", "userId", "roomId", "clientIp", "reason");
                });
      }
    }

    @Test
    @DisplayName("기록 거부 연결의 채팅은 chat_send가 번호 없이 opted_out이다")
    void recordsOptedOutChat() throws Exception {
      Client u1 =
          connect(
                  U1,
                  Map.of(),
                  Map.of("X-Yris-No-Track", "1", "X-Yris-Visitor-Id", VISITOR.toString()))
              .subscribeChat(R1);
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        u1.sendText(R1, "optout01", "거부");
        assertThat(u1.nextChat()).isNotNull();

        assertThat(lines(logs, "chat_send"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("visitor_id", null)
                        .containsEntry("visitor_source", "opted_out"));
      }
    }

    @Test
    @DisplayName("같은 번호로 웹에서 입장하고 확장으로 접속하면 room_join은 web, connect는 extension이고 두 줄 번호가 같다")
    void joinsOnWebThenConnectsFromExtension() throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        HttpResponse<String> joined =
            HttpClient.newHttpClient()
                .send(
                    HttpRequest.newBuilder(
                            URI.create("http://localhost:" + port + "/v1/rooms/" + R1 + "/join"))
                        .header("Authorization", "Bearer " + TestTokens.access(U3))
                        .header("Origin", "https://yris.live")
                        .header("X-Yris-Visitor-Id", VISITOR.toString())
                        .POST(HttpRequest.BodyPublishers.noBody())
                        .build(),
                    HttpResponse.BodyHandlers.ofString());
        assertThat(joined.statusCode()).as(joined.body()).isEqualTo(200);
        connect(U3, Map.of("Origin", EXTENSION), Map.of("X-Yris-Visitor-Id", VISITOR.toString()));

        assertThat(lines(logs, "room_join"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("client", "web")
                        .containsEntry("visitor_id", VISITOR.toString()));
        assertThat(lines(logs, "connect"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("client", "extension")
                        .containsEntry("visitor_id", VISITOR.toString()));
      }
    }
  }
}
