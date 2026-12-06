package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.chat.dto.interdomain.command.SendChatCommand;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.common.web.StompErrors;
import com.yris.cowatch.slacknotify.service.SlackNotifier;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ProblemDetail;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;

/**
 * 전송의 호출 스레드 구간 — 권한 확인과 검증. 저장·방송(비동기 구간)은 {@code ChatSendIntegrationTest}가 실제 Redis·DynamoDB 위에서
 * 본다. 비동기 구간 중 Slack 알림을 넣는 조건만 여기서 흉내 낸 저장 결과로 본다.
 */
class ChatSendServiceTest {

  private static final String ROOM = "r_room";
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String SESSION = "session-1";
  private static final String DESTINATION = "/app/rooms/r_room/chat";

  private final RoomAccess roomAccess = mock(RoomAccess.class);
  private final SessionControl sessionControl = mock(SessionControl.class);

  private final ChatAdmissionScript admission = mock(ChatAdmissionScript.class);

  private final ProfanityJudge profanityJudge = mock(ProfanityJudge.class);
  private final DynamoDbAsyncClient dynamoDb = mock(DynamoDbAsyncClient.class);
  private final RoomEventBus roomEventBus = mock(RoomEventBus.class);
  private final StompErrors stompErrors = mock(StompErrors.class);
  private final SlackNotifier slackNotifier = mock(SlackNotifier.class);
  private final UsageEventRecorder usageEvents = mock(UsageEventRecorder.class);
  private final ChatExecutor chatExecutor = new ChatExecutor(new SimpleMeterRegistry(), 1);
  private final SyncStateProvider syncStates = mock(SyncStateProvider.class);
  private final ChatSendService service =
      new ChatSendService(
          roomAccess,
          sessionControl,
          admission,
          profanityJudge,
          dynamoDb,
          new ChatDynamoDbConfig.Properties("ap-northeast-2", null, "chat"),
          mock(MessageIds.class),
          mock(DisplayNameResolver.class),
          roomEventBus,
          stompErrors,
          slackNotifier,
          usageEvents,
          chatExecutor,
          new MessageExpiry(Clock.systemUTC(), Duration.ofDays(90)),
          syncStates);

  @AfterEach
  void shutdown() {
    chatExecutor.shutdown();
  }

  @Test
  @DisplayName("강퇴된 사용자가 보내면 kicked로 알리고 그 방 연결을 회수한다")
  void revokesKickedSender() {
    doThrow(new RoomAccessException(RoomErrorCode.KICKED))
        .when(roomAccess)
        .requireMember(ROOM, USER);

    service.send(command("req12345", "안녕"));

    verify(stompErrors).sendToSession(SESSION, RoomErrorCode.KICKED, DESTINATION, "req12345");
    verify(sessionControl).revoke(ROOM, USER);
    verifyNoInteractions(admission, dynamoDb, roomEventBus);
  }

  @Test
  @DisplayName("참여자가 아니면 not-a-member로 알리고 연결은 회수하지 않는다")
  void notifiesNonMemberWithoutRevoking() {
    doThrow(new RoomAccessException(RoomErrorCode.NOT_A_MEMBER))
        .when(roomAccess)
        .requireMember(ROOM, USER);

    service.send(command("req12345", "안녕"));

    verify(stompErrors).sendToSession(SESSION, RoomErrorCode.NOT_A_MEMBER, DESTINATION, "req12345");
    verifyNoInteractions(sessionControl, admission, dynamoDb, roomEventBus);
  }

  @ParameterizedTest(name = "요청 ID {0}")
  @NullSource
  @ValueSource(strings = {"ab", "가나다라마바사아"})
  @DisplayName("요청 ID가 없거나 형식이 틀리면 Redis·저장소를 부르기 전에 chat-invalid-request로 거부한다")
  void rejectsInvalidRequestId(String requestId) {
    assertRejected(command(requestId, "안녕"), ChatErrorCode.INVALID_REQUEST);
  }

  @Test
  @DisplayName("본문에 문자열 text가 없으면 Redis·저장소를 부르기 전에 chat-invalid-request로 거부한다")
  void rejectsMissingText() {
    assertRejected(command("req12345", null), ChatErrorCode.INVALID_REQUEST);
  }

  @Test
  @DisplayName("정규화 뒤 보이는 글자가 없으면 Redis·저장소를 부르기 전에 chat-empty로 거부한다")
  void rejectsEmptyText() {
    assertRejected(command("req12345", " \n "), ChatErrorCode.EMPTY);
  }

  @Nested
  @DisplayName("메시지 종류(FDH-352)")
  class Kinds {

    private static final UsageContext BOT = new UsageContext(null, false, null, true);

    @Test
    @DisplayName("케이스 2 — 사람이 notice를 보내면 Redis·저장소를 부르기 전에 chat-invalid-request로 거부한다")
    void rejectsNoticeFromPerson() {
      assertRejected(
          command("req12345", "안녕", "notice", UsageContext.NONE), ChatErrorCode.INVALID_REQUEST);
    }

    @ParameterizedTest(name = "시스템 계정 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("케이스 3 — 누구든 join을 보내면 chat-invalid-request로 거부한다")
    void rejectsJoinFromAnyone(boolean systemAccount) {
      assertRejected(
          command("req12345", "안녕", "join", new UsageContext(null, false, null, systemAccount)),
          ChatErrorCode.INVALID_REQUEST);
    }

    @ParameterizedTest(name = "kind {0}")
    @ValueSource(strings = {"x", "chat", "1", "NOTICE"})
    @DisplayName("케이스 4 — 모르는 종류는 시스템 계정이어도 chat-invalid-request로 거부한다")
    void rejectsUnknownKind(String kind) {
      assertRejected(command("req12345", "안녕", kind, BOT), ChatErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("케이스 1 — 종류 없는 메시지는 저장하고 원소에 t를 싣지 않는다")
    void storesChatWithoutKind() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(dynamoDb.putItem(any(PutItemRequest.class)))
          .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));

      service.send(command("req12345", "안녕"));

      ChatWireElement element = published();
      assertThat(element.kind()).isNull();
      assertThat(element.text()).isEqualTo("안녕");
    }

    @Test
    @DisplayName("케이스 5 — 시스템 계정의 notice는 저장하지 않고 t=notice로 방송하며 Slack 알림·chat_send를 남기지 않는다")
    void broadcastsNoticeWithoutStoring() {
      admits(new ChatAdmission.Accepted("m_1"));

      service.send(command("req12345", "다음 화로 넘어가요", "notice", BOT));

      ChatWireElement element = published();
      assertThat(element.kind()).isEqualTo("notice");
      assertThat(element.messageId()).isEqualTo("m_1");
      assertThat(element.text()).isEqualTo("다음 화로 넘어가요");
      assertThat(element.requestId()).isEqualTo("req12345");
      verifyNoInteractions(dynamoDb, slackNotifier, usageEvents);
    }

    @Test
    @DisplayName("재전송 확인에 걸린 notice는 같은 messageId로 다시 방송하고 저장하지 않는다")
    void rebroadcastsDuplicateNotice() {
      admits(new ChatAdmission.Duplicate("m_1"));

      service.send(command("req12345", "다음 화로 넘어가요", "notice", BOT));

      assertThat(published().messageId()).isEqualTo("m_1");
      verifyNoInteractions(dynamoDb, slackNotifier, usageEvents);
    }

    @Test
    @DisplayName("케이스 6 — 시스템 계정도 종류 없이 보내면 사람 메시지처럼 저장한다")
    void storesBotChat() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(dynamoDb.putItem(any(PutItemRequest.class)))
          .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));

      service.send(command("req12345", "안녕", null, BOT));

      verify(dynamoDb, timeout(2_000)).putItem(any(PutItemRequest.class));
      assertThat(published().kind()).isNull();
    }

    private ChatWireElement published() {
      ArgumentCaptor<Object> element = ArgumentCaptor.forClass(Object.class);
      verify(roomEventBus, timeout(2_000))
          .publish(eq(ROOM), eq("chat"), eq("chat.message"), element.capture());
      return (ChatWireElement) element.getValue();
    }
  }

  @Nested
  @DisplayName("동기화 시점")
  class SyncPoint {

    @Test
    @DisplayName("방 동기화 상태가 있으면 그 회차·재생 위치를 항목에 싣는다")
    void storesEpisodeAndPosition() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(syncStates.current(ROOM))
          .thenReturn(
              Optional.of(
                  new SyncState(
                      new EpisodeRef(42L, 1, 1), true, 754_000L, Instant.now(), 3L, null)));

      Map<String, AttributeValue> item = storedItem();

      assertThat(item.get("cowatchEpisodeId").n()).isEqualTo("42");
      assertThat(item.get("positionMs").n()).isEqualTo("754000");
    }

    @Test
    @DisplayName("동기화 상태가 없으면 두 칸 없이 저장한다")
    void omitsWhenAbsent() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(syncStates.current(ROOM)).thenReturn(Optional.empty());

      assertThat(storedItem()).doesNotContainKeys("cowatchEpisodeId", "positionMs");
    }

    @Test
    @DisplayName("동기화 상태 읽기가 실패해도 두 칸 없이 저장한다 — 전송은 막지 않는다")
    void omitsWhenReadFails() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(syncStates.current(ROOM)).thenThrow(new IllegalStateException("redis down"));

      assertThat(storedItem()).doesNotContainKeys("cowatchEpisodeId", "positionMs");
    }

    private Map<String, AttributeValue> storedItem() {
      when(dynamoDb.putItem(any(PutItemRequest.class)))
          .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));

      service.send(command("req12345", "안녕"));

      ArgumentCaptor<PutItemRequest> request = ArgumentCaptor.forClass(PutItemRequest.class);
      verify(dynamoDb, timeout(2_000)).putItem(request.capture());
      return request.getValue().item();
    }
  }

  @Nested
  @DisplayName("Slack 알림")
  class SlackNotify {

    @Test
    @DisplayName("새 항목이 저장되면 그 방의 알림을 넣는다")
    void notifiesFreshItem() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(dynamoDb.putItem(any(PutItemRequest.class)))
          .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));

      service.send(command("req12345", "안녕"));

      verify(slackNotifier, timeout(2_000)).messageStored(ROOM, false);
    }

    @Test
    @DisplayName("시스템 계정 연결이 보낸 새 항목은 그 표시를 알림에 넘긴다 — 발송기가 버린다(FDH-336 케이스 23의 입력)")
    void passesSystemAccountFlag() {
      admits(new ChatAdmission.Accepted("m_1"));
      when(dynamoDb.putItem(any(PutItemRequest.class)))
          .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));

      service.send(
          new SendChatCommand(
              ROOM,
              USER,
              SESSION,
              "req12345",
              "안녕",
              null,
              "203.0.113.7",
              new UsageContext(null, false, null, true)));

      verify(slackNotifier, timeout(2_000)).messageStored(ROOM, true);
    }

    @Test
    @DisplayName("재전송이 기존 항목으로 끝나면 다시 방송하되 다시 알리지 않는다")
    void skipsExistingItem() {
      admits(new ChatAdmission.Duplicate("m_1"));
      when(dynamoDb.putItem(any(PutItemRequest.class)))
          .thenReturn(
              CompletableFuture.failedFuture(
                  ConditionalCheckFailedException.builder()
                      .item(
                          Map.of(
                              "roomId", AttributeValue.fromS(ROOM),
                              "messageId", AttributeValue.fromS("m_1"),
                              "userId", AttributeValue.fromS(USER.toString()),
                              "text", AttributeValue.fromS("안녕"),
                              "requestId", AttributeValue.fromS("req12345")))
                      .build()));

      service.send(command("req12345", "안녕"));

      verify(roomEventBus, timeout(2_000)).publish(eq(ROOM), eq("chat"), eq("chat.message"), any());
      verify(slackNotifier, never()).messageStored(any(), anyBoolean());
    }

    @Test
    @DisplayName("도배로 거부되면 알리지 않는다")
    void skipsRateLimited() {
      admits(new ChatAdmission.RateLimited());

      service.send(command("req12345", "안녕"));

      verify(stompErrors, timeout(2_000)).sendToSession(eq(SESSION), any(ProblemDetail.class));
      verifyNoInteractions(slackNotifier, dynamoDb);
    }
  }

  private void admits(ChatAdmission result) {
    when(profanityJudge.judge(any())).thenReturn(ModerationStatus.CLEAN);
    when(admission.admit(eq(ROOM), eq(USER), eq("req12345"), any()))
        .thenReturn(CompletableFuture.completedFuture(result));
  }

  private void assertRejected(SendChatCommand command, ChatErrorCode expected) {
    assertThatThrownBy(() -> service.send(command))
        .isInstanceOfSatisfying(
            ChatException.class, rejected -> assertThat(rejected.errorCode()).isEqualTo(expected));
    verifyNoInteractions(admission, dynamoDb, roomEventBus);
  }

  private static SendChatCommand command(String requestId, String text) {
    return command(requestId, text, null, UsageContext.NONE);
  }

  private static SendChatCommand command(
      String requestId, String text, String kind, UsageContext usage) {
    return new SendChatCommand(ROOM, USER, SESSION, requestId, text, kind, "203.0.113.7", usage);
  }
}
