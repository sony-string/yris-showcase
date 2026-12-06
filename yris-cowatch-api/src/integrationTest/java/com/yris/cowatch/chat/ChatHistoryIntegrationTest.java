package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.NullNode;

class ChatHistoryIntegrationTest extends ChatIntegrationTestSupport {

  @MockitoSpyBean DynamoDbAsyncClient spiedDynamoDb;
  @MockitoSpyBean DisplayNameResolver displayNames;

  @Nested
  @DisplayName("최근 50개")
  class Recent {

    @Test
    @DisplayName("120개 쌓인 방은 71~120번째 50개를 오래된 것부터 준다")
    void returnsLatestFifty() throws Exception {
      List<String> ids = store(R1, U1, 120);

      JsonNode messages = messagesOf(getMessages(R1, U1));

      assertThat(messages).hasSize(50);
      assertThat(messages.get(0).get("messageId").asString()).isEqualTo(ids.get(70));
      assertThat(messages.get(49).get("messageId").asString()).isEqualTo(ids.get(119));
      assertThat(messages.get(0).get("text").asString()).isEqualTo("메시지 71");
    }

    @Test
    @DisplayName("50개보다 적게 쌓인 방은 있는 만큼 준다")
    void returnsWhatExists() throws Exception {
      store(R1, U1, 12);

      assertThat(messagesOf(getMessages(R1, U1))).hasSize(12);
    }

    @Test
    @DisplayName("빈 방은 빈 목록을 준다")
    void returnsEmptyList() throws Exception {
      assertThat(getMessages(R2, U2).body()).isEqualTo("{\"messages\":[]}");
    }

    @Test
    @DisplayName("회차가 바뀌어도 방 전체에서 최근 50개를 센다")
    void ignoresEpisodes() throws Exception {
      List<String> before = store(R1, U1, 40);
      List<String> after = store(R1, U2, 30);

      JsonNode messages = messagesOf(getMessages(R1, U1));

      assertThat(messages).hasSize(50);
      assertThat(messages.get(0).get("messageId").asString()).isEqualTo(before.get(20));
      assertThat(messages.get(49).get("messageId").asString()).isEqualTo(after.get(29));
    }

    @Test
    @DisplayName("방금 저장된 것까지 읽도록 강한 일관성·역순·50개로 조회한다")
    void queriesConsistentlyNewestFirst() throws Exception {
      getMessages(R1, U1);

      ArgumentCaptor<java.util.function.Consumer<QueryRequest.Builder>> captor = captorOfQuery();
      verify(spiedDynamoDb).query(captor.capture());
      QueryRequest.Builder builder = QueryRequest.builder();
      captor.getValue().accept(builder);
      assertThat(builder.build())
          .extracting(
              QueryRequest::consistentRead, QueryRequest::scanIndexForward, QueryRequest::limit)
          .containsExactly(true, false, 50);
    }
  }

  @Nested
  @DisplayName("응답 모양")
  class Shape {

    @Test
    @DisplayName("응답을 캐시하지 않게 한다")
    void forbidsCaching() throws Exception {
      assertThat(getMessages(R1, U1).headers().firstValue("Cache-Control")).hasValue("no-store");
    }

    @Test
    @DisplayName("항목마다 messageId·sender·text·requestId·moderation을 싣는다")
    void hasContractFields() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);
      u1.sendText(R1, "shape123", "모양 확인");
      u1.nextChat();

      JsonNode message = messagesOf(getMessages(R1, U1)).get(0);
      assertThat(message.get("messageId").asString()).matches("^m_[0-9a-f]{32}$");
      assertThat(message.get("sender").get("userId").asString()).isEqualTo(U1.toString());
      assertThat(message.get("sender").get("nickname").asString()).isEqualTo("민우");
      assertThat(message.get("sender").get("nicknameCode").asString()).isEqualTo("001233");
      assertThat(message.get("text").asString()).isEqualTo("모양 확인");
      assertThat(message.get("requestId").asString()).isEqualTo("shape123");
      assertThat(message.get("moderation").asString()).isEqualTo("clean");
    }

    @Test
    @DisplayName("닉네임을 모르면 실시간 원소에서 n·k를 뺀다")
    void omitsUnknownNicknameInRealtime() throws Exception {
      doReturn(Map.of()).when(displayNames).resolve(any());
      Client u1 = connect(U1).subscribeChat(R1);

      u1.sendText(R1, "anon1234", "이름 없음");

      JsonNode element = u1.nextChat();
      assertThat(element.get("n")).isNull();
      assertThat(element.get("k")).isNull();
    }

    @Test
    @DisplayName("닉네임을 모르면 최근 대화의 닉네임을 null로 내고 조회는 성공한다")
    void nullsUnknownNicknameInHistory() throws Exception {
      store(R1, U1, 1);
      doReturn(Map.of()).when(displayNames).resolve(any());

      JsonNode sender = messagesOf(getMessages(R1, U1)).get(0).get("sender");

      assertThat(sender.get("nickname")).isEqualTo(NullNode.getInstance());
      assertThat(sender.get("nicknameCode")).isEqualTo(NullNode.getInstance());
    }
  }

  @Nested
  @DisplayName("조회 권한과 실패")
  class Denied {

    static Stream<Arguments> deniedRequests() {
      return Stream.of(
          Arguments.of("비참여", R2, U1, 403, "not-a-member"),
          Arguments.of("종료된 방", R3, U1, 409, "room-ended"),
          Arguments.of("없는 방", "r_ffffffffffff7fff8fffffffffffffff", U1, 404, "room-not-found"),
          Arguments.of("토큰 없음", R1, null, 401, "unauthenticated"));
    }

    @ParameterizedTest(name = "{0}이면 {3} {4}로 거부한다")
    @MethodSource("deniedRequests")
    @DisplayName("조회할 수 없는 요청은 계약 슬러그로 거부한다")
    void rejectsByRoomState(String label, String roomId, UUID userId, int status, String type)
        throws Exception {
      assertProblem(getMessages(roomId, userId), status, type);
    }

    @Test
    @DisplayName("저장소가 응답하지 않으면 503 chat-unavailable로 응답한다")
    void failsWhenStorageHangs() throws Exception {
      TestcontainersConfiguration.pauseDynamoDb();
      try {
        assertProblem(getMessages(R1, U1), 503, "chat-unavailable");
      } finally {
        TestcontainersConfiguration.unpauseDynamoDb();
      }
    }

    private void assertProblem(HttpResponse<String> response, int status, String type) {
      assertThat(response.statusCode()).isEqualTo(status);
      assertThat(JSON.readTree(response.body()).get("type").asString()).isEqualTo(type);
    }
  }

  /** 직접 넣는 메시지의 발급 시각 — 묶음을 여러 번 넣어도 뒤 묶음이 더 늦다. */
  private long clock = System.currentTimeMillis();

  /** 방에 {@code count}개를 발급 시각 순서대로 직접 넣고 messageId를 순서대로 돌려준다. */
  private List<String> store(String roomId, UUID userId, int count) {
    List<String> ids = new ArrayList<>();
    for (int n = 0; n < count; n++) {
      String id = String.format("m_%012x7%03x8%015x", clock++, n, n);
      ids.add(id);
      Map<String, AttributeValue> item =
          Map.of(
              "roomId", AttributeValue.fromS(roomId),
              "messageId", AttributeValue.fromS(id),
              "userId", AttributeValue.fromS(userId.toString()),
              "text", AttributeValue.fromS("메시지 " + (n + 1)),
              "requestId", AttributeValue.fromS(String.format("seed%04d", n)));
      dynamoDb.putItem(p -> p.tableName(tables.tableName()).item(item)).join();
    }
    return ids;
  }

  private static JsonNode messagesOf(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(200);
    return JSON.readTree(response.body()).get("messages");
  }

  @SuppressWarnings("unchecked")
  private static ArgumentCaptor<java.util.function.Consumer<QueryRequest.Builder>> captorOfQuery() {
    return ArgumentCaptor.forClass(java.util.function.Consumer.class);
  }
}
