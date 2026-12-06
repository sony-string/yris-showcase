package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.room.RoomAccess;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import tools.jackson.databind.JsonNode;

/**
 * SPEC-FDH-239-report-api 케이스 10~40. 30은 리포지토리 테스트, 31은 응답 모양 테스트, 34·35·37·39는 로그 테스트, 38은 서비스 단위
 * 테스트가 맡는다.
 */
class ChatReportIntegrationTest extends ChatReportIntegrationTestSupport {

  private static final String VIEWER_COUNT = "room.viewer-count";

  private static final String NO_ROOM = "r_" + "0".repeat(32);

  @MockitoSpyBean DynamoDbAsyncClient spiedDynamoDb;
  @MockitoSpyBean RoomAccess roomAccess;
  @MockitoSpyBean RoomEventBus roomEventBus;

  @Nested
  @DisplayName("접수")
  class Accept {

    @Test
    @DisplayName("케이스 10·14 — 신고 한 건이 컬럼 8개 한 행으로 저장되고 200 빈 본문이다")
    void storesOneRow() throws Exception {
      String m1 = seedMessage(R1, U2, "스포 있음");

      assertThat(outcomeOf(report(U1, R1, m1, reason("SPOILER")))).isEqualTo("accepted");

      Map<String, Object> row = db.queryForMap("SELECT * FROM chat_report");
      assertThat(row)
          .containsEntry("room_id", R1)
          .containsEntry("message_id", m1)
          .containsEntry("reported_user_id", U2)
          .containsEntry("reporter_user_id", U1)
          .containsEntry("reason", "SPOILER")
          .containsEntry("reason_text", null);
      assertThat(row.get("created_at")).isNotNull();
      assertThat(row.keySet())
          .containsExactlyInAnyOrder(
              "id",
              "room_id",
              "message_id",
              "reported_user_id",
              "reporter_user_id",
              "reason",
              "reason_text",
              "created_at");
    }

    @Test
    @DisplayName("기타 사유는 정규화한 직접 입력을 저장한다")
    void storesNormalizedReasonText() throws Exception {
      String m1 = seedMessage(R1, U2, "본문");

      outcomeOf(report(U1, R1, m1, "{\"reason\":\"OTHER\",\"reasonText\":\"  광고\\n  링크  \"}"));

      assertThat(db.queryForObject("SELECT reason_text FROM chat_report", String.class))
          .isEqualTo("광고 링크");
    }

    @Test
    @DisplayName("케이스 11 — 가이드 미지원 방의 메시지도 접수한다")
    void acceptsInAnyRoom() throws Exception {
      String m5 = seedMessage(R2, U1, "R2 메시지");

      assertThat(outcomeOf(report(U2, R2, m5, reason("ABUSE")))).isEqualTo("accepted");
      assertThat(rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("케이스 12 — 작성자가 방에 없어도(강퇴) 접수한다")
    void acceptsWhenAuthorLeft() throws Exception {
      String m4 = seedMessage(R1, U4, "강퇴된 사람 메시지");

      assertThat(outcomeOf(report(U1, R1, m4, reason("ABUSE")))).isEqualTo("accepted");
    }

    @Test
    @DisplayName("케이스 13 — 방이 끝나고 방 기록이 초기화돼도 신고 행은 남는다")
    void keepsRowAfterRoomEnds() throws Exception {
      String m1 = seedMessage(R1, U2, "본문");
      outcomeOf(report(U1, R1, m1, reason("SPOILER")));

      assertThat(post("/stub/rooms/" + R1 + "/end", "{}").statusCode()).isLessThan(300);
      assertThat(post("/stub/reset", "").statusCode()).isLessThan(300);

      assertThat(rowCount()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("거부")
  class Reject {

    static Stream<Arguments> denied() {
      return Stream.of(
          Arguments.of("케이스 15 비참가자", U1, R2, "not-a-member"),
          // 방 참여 확인은 강퇴를 계약 3-4절의 kicked로 낸다 — 거부 사유는 requireMember 슬러그 그대로다.
          Arguments.of("케이스 16 강퇴자", U4, R1, "kicked"),
          Arguments.of("케이스 17 종료된 방", U1, R3, "room-ended"),
          Arguments.of("케이스 18 없는 방", U1, NO_ROOM, "room-not-found"));
    }

    @ParameterizedTest(name = "{0} → rejected:{3}")
    @MethodSource("denied")
    @DisplayName("방 참여 확인에 걸리면 그 슬러그로 거부하고 행을 쓰지 않는다")
    void rejectsByRoomAccess(String label, UUID reporter, String roomId, String slug)
        throws Exception {
      String message = seedMessage(roomId, U2, "본문");

      assertThat(outcomeOf(report(reporter, roomId, message, reason("ABUSE"))))
          .isEqualTo("rejected:" + slug);
      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("케이스 19 — 다른 방의 messageId는 message-not-found다")
    void rejectsMessageOfOtherRoom() throws Exception {
      String m5 = seedMessage(R2, U2, "R2 메시지");

      assertThat(outcomeOf(report(U1, R1, m5, reason("ABUSE"))))
          .isEqualTo("rejected:message-not-found");
    }

    @Test
    @DisplayName("케이스 20 — 자기 메시지는 own-message다")
    void rejectsOwnMessage() throws Exception {
      String m1 = seedMessage(R1, U2, "내 메시지");

      assertThat(outcomeOf(report(U2, R1, m1, reason("ABUSE")))).isEqualTo("rejected:own-message");
      assertThat(rowCount()).isZero();
    }

    @ParameterizedTest(name = "본문 [{0}]")
    @ValueSource(strings = {"hello", "[]", "{}", ""})
    @DisplayName("케이스 21 — 형식 위반은 200 invalid-request이고 방·채팅 저장소를 부르지 않는다")
    void rejectsMalformedWithoutCallingStores(String body) throws Exception {
      String m1 = seedMessage(R1, U2, "본문");

      assertThat(outcomeOf(report(U1, R1, m1, body))).isEqualTo("rejected:invalid-request");
      verify(roomAccess, never()).requireMember(anyString(), any());
      verify(spiedDynamoDb, never()).getItem(any(GetItemRequest.class));
    }

    @Test
    @DisplayName("케이스 21 — messageId 형식 위반도 200 invalid-request다")
    void rejectsMalformedMessageId() throws Exception {
      assertThat(outcomeOf(report(U1, R1, "m_XYZ", reason("ABUSE"))))
          .isEqualTo("rejected:invalid-request");
    }
  }

  @Nested
  @DisplayName("중복 무시")
  class Duplicate {

    @Test
    @DisplayName("케이스 22 — 같은 신고자가 사유를 바꿔 다시 신고해도 첫 행 그대로다")
    void ignoresReReport() throws Exception {
      String m1 = seedMessage(R1, U2, "본문");
      outcomeOf(report(U1, R1, m1, reason("SPOILER")));

      assertThat(outcomeOf(report(U1, R1, m1, reason("ABUSE")))).isEqualTo("duplicate");
      assertThat(db.queryForList("SELECT reason FROM chat_report", String.class))
          .containsExactly("SPOILER");
    }

    @Test
    @DisplayName("케이스 23 — 서로 다른 신고자는 신고마다 한 행이다")
    void storesEachReporter() throws Exception {
      String m4 = seedMessage(R1, U4, "본문");

      outcomeOf(report(U1, R1, m4, reason("SPOILER")));
      outcomeOf(report(U2, R1, m4, reason("ABUSE")));
      outcomeOf(report(U3, R1, m4, reason("FLOOD")));

      assertThat(db.queryForList("SELECT reporter_user_id, reason FROM chat_report"))
          .extracting(row -> row.get("reporter_user_id") + " " + row.get("reason"))
          .containsExactlyInAnyOrder(U1 + " SPOILER", U2 + " ABUSE", U3 + " FLOOD");
    }

    @Test
    @DisplayName("케이스 24 — 같은 신고를 동시에 10번 보내면 행 1, 접수 1·중복 9다")
    void keepsOneRowUnderConcurrency() throws Exception {
      String m1 = seedMessage(R1, U2, "본문");
      CountDownLatch start = new CountDownLatch(1);
      List<Future<String>> results = new ArrayList<>();
      try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
        for (int i = 0; i < 10; i++) {
          results.add(
              pool.submit(
                  () -> {
                    start.await();
                    return outcomeOf(report(U1, R1, m1, reason("SPOILER")));
                  }));
        }
        start.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<String> result : results) {
          outcomes.add(result.get());
        }
        assertThat(outcomes).containsOnly("accepted", "duplicate");
        assertThat(outcomes).filteredOn("accepted"::equals).hasSize(1);
      }
      assertThat(rowCount()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("신고 제한")
  class RateLimit {

    @Test
    @DisplayName("케이스 29 — 운영자가 설정 행을 바꾸면 재기동 없이 다음 요청부터 적용된다")
    void appliesLimitChangeImmediately() throws Exception {
      reportMany(10);
      db.update("UPDATE chat_report_limit SET max_count = 10, updated_at = now() WHERE id = 1");

      assertThat(outcomeOf(report(U1, R1, seedMessage(R1, U2, "다음"), reason("ABUSE"))))
          .isEqualTo("rate-limited");
    }

    /** U1이 U2의 서로 다른 메시지를 count개 신고하고, 신고한 messageId를 돌려준다. */
    private List<String> reportMany(int count) throws Exception {
      List<String> ids = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        String id = seedMessage(R1, U2, "메시지 " + i);
        assertThat(outcomeOf(report(U1, R1, id, reason("ABUSE")))).isEqualTo("accepted");
        ids.add(id);
      }
      return ids;
    }
  }

  @Nested
  @DisplayName("응답과 전달")
  class Response {

    @Test
    @DisplayName("케이스 32 — stub은 처리 구분 넷을 헤더에 싣는다")
    void exposesOutcomeInStub() throws Exception {
      String m1 = seedMessage(R1, U2, "본문");

      assertThat(outcomeOf(report(U1, R1, m1, reason("SPOILER")))).isEqualTo("accepted");
      assertThat(outcomeOf(report(U1, R1, m1, reason("SPOILER")))).isEqualTo("duplicate");
      db.update("UPDATE chat_report_limit SET max_count = 1 WHERE id = 1");
      assertThat(outcomeOf(report(U1, R1, seedMessage(R1, U2, "둘째"), reason("ABUSE"))))
          .isEqualTo("rate-limited");
      assertThat(outcomeOf(report(U2, R1, m1, reason("ABUSE")))).isEqualTo("rejected:own-message");
    }

    @Test
    @DisplayName("케이스 33 — 신고는 다른 참가자에게 아무것도 보내지 않는다")
    void deliversNothing() throws Exception {
      String m1 = seedMessage(R1, U2, "본문");
      Client u2 = connect(U2).subscribeChat(R1);
      Client u3 = connect(U3).subscribeChat(R1);
      // 접속 상태가 구독마다 내는 시청자 수 이벤트는 신고와 무관하다 — 거르고 본다
      BlockingQueue<JsonNode> roomEvents =
          new LinkedBlockingQueue<>() {
            @Override
            public boolean add(JsonNode event) {
              return VIEWER_COUNT.equals(event.path("type").asString()) || super.add(event);
            }
          };
      u2.subscribe("/topic/rooms/" + R1 + "/room", roomEvents);
      u3.subscribe("/topic/rooms/" + R1 + "/room", roomEvents);

      assertThat(outcomeOf(report(U1, R1, m1, reason("SPOILER")))).isEqualTo("accepted");

      Thread.sleep(QUIET.toMillis());
      assertThat(u2.chat).isEmpty();
      assertThat(u3.chat).isEmpty();
      assertThat(roomEvents).isEmpty();
      verify(roomEventBus, never())
          .publish(anyString(), anyString(), argThat(type -> !VIEWER_COUNT.equals(type)), any());
    }

    @Test
    @DisplayName("테스트 클라이언트 페이지가 신고 스크립트를 싣는다")
    void servesTestClientReportScript() throws Exception {
      assertThat(getPath("/stub/chat-test/index.html").body())
          .contains("<script src=\"report.js\"></script>");
      HttpResponse<String> script = getPath("/stub/chat-test/report.js");
      assertThat(script.statusCode()).isEqualTo(200);
      assertThat(script.body()).contains("X-Report-Outcome");
    }

    @Test
    @DisplayName("케이스 36 — 토큰이 없으면 401 unauthenticated다")
    void requiresToken() throws Exception {
      HttpResponse<String> response = report(null, R1, seedMessage(R1, U2, "본문"), "hello");

      assertThat(response.statusCode()).isEqualTo(401);
      assertThat(JSON.readTree(response.body()).get("type").asString())
          .isEqualTo("unauthenticated");
      assertThat(rowCount()).isZero();
    }
  }

  @Test
  @DisplayName("케이스 40 — 메시지 확인은 강한 일관성 GetItem으로 작성자·본문·종류(FDH-352)만 읽는다")
  void readsMessageConsistently() throws Exception {
    String m1 = seedMessage(R1, U2, "본문");

    outcomeOf(report(U1, R1, m1, reason("SPOILER")));

    ArgumentCaptor<GetItemRequest> captor = ArgumentCaptor.forClass(GetItemRequest.class);
    verify(spiedDynamoDb).getItem(captor.capture());
    GetItemRequest request = captor.getValue();
    assertThat(request.consistentRead()).isTrue();
    assertThat(request.key())
        .containsEntry("roomId", AttributeValue.fromS(R1))
        .containsEntry("messageId", AttributeValue.fromS(m1));
    assertThat(request.projectionExpression()).isEqualTo("userId, #t, #k");
    assertThat(request.expressionAttributeNames())
        .containsEntry("#t", "text")
        .containsEntry("#k", "kind");
  }
}
