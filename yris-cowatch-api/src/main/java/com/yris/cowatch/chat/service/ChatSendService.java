package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.dto.interdomain.command.SendChatCommand;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.common.web.StompErrors;
import com.yris.cowatch.slacknotify.service.SlackNotifier;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.ReturnValuesOnConditionCheckFailure;

/**
 * 채팅 전송 — 참여 권한 확인 → 검증 → 수락 판정(재전송 확인·도배 판정) → 욕설 판정 → 조건부 저장 → 닉네임 조회 → 방송.
 *
 * <p>저장이 확인된 메시지만 방송한다. 방송된 메시지가 최근 대화 조회에서 빠지는 일이 없게 하기 위해서다. 그 대신 저장을 기다리는 동안 STOMP 수신 스레드를 붙잡지
 * 않도록, 검증 뒤의 단계는 전부 비동기로 잇고 닉네임 조회·방송은 채팅 전용 스레드 풀에서 한다.
 *
 * <p>같은 요청의 재전송은 수락 판정의 재전송 확인 키가 처음 발급한 messageId를 돌려주고, DynamoDB 조건부 저장이 그 messageId에 두 번째 항목을
 * 막는다. 조건이 실패했을 때 기존 항목이 같은 사용자·같은 요청이면 먼저 저장된 본문으로 다시 방송한다 — 클라이언트는 messageId로 한 번만 그린다.
 *
 * <p>욕설 판정(FDH-240)은 저장 항목을 만들 때 본문만 보고 한다 — 보낸 사람·받는 사람의 클린챗 설정과 무관하다. 결과는 항목의 {@code moderation}에
 * 남고 방송은 저장값을 싣는다. 재전송이 기존 항목으로 끝나면 새 본문의 판정은 버려지고 기존 항목의 본문·처리 상태로 방송한다 — 방송값이 저장값과 같아야 해서다.
 *
 * <p>새 항목이 저장되면 Slack 알림(FDH-300)을 대기열에 넣고 이용 사건 {@code chat_send}를 남긴다. 기다리지 않고, 알림·기록의 성패는 전송에
 * 영향을 주지 않는다.
 *
 * <p>메시지 종류({@link MessageKind}, FDH-352)는 검증 단계에서 본다 — 모르는 종류나 보낼 수 없는 종류는 {@link
 * ChatErrorCode#INVALID_REQUEST}다. 저장하지 않는 종류(안내)는 수락 판정 뒤 저장 없이 원소에 {@code t}를 붙여 방송한다 — 새 항목이
 * 없으므로 Slack 알림·{@code chat_send}도 없다.
 *
 * <p>저장 항목에는 전송을 받은 순간의 방 동기화 시점 — 회차({@code cowatchEpisodeId})와 재생 위치({@code positionMs}) — 을 싣는다.
 * 같은 회차의 지난 채팅을 다시 보여 주기 위한 칸이다. 동기화 상태가 아직 없거나 읽기가 실패하면 두 칸을 빼고 저장한다 — 전송은 막지 않는다. 이 칸이 생기기 전 항목에도
 * 두 칸이 없다.
 */
@Slf4j
@Service
public class ChatSendService {

  private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{8,36}");

  /** 도배 거부 {@code detail}. 한도·남은 시간을 싣지 않는다 — 도배하는 사람에게 한도를 알려 주지 않기 위해서다. */
  static final String RATE_LIMITED_DETAIL = "Too many messages. Try again shortly.";

  private final RoomAccess roomAccess;
  private final SessionControl sessionControl;
  private final ChatAdmissionScript admission;
  private final ProfanityJudge profanityJudge;
  private final DynamoDbAsyncClient dynamoDb;
  private final String tableName;
  private final MessageIds messageIds;
  private final DisplayNameResolver displayNames;
  private final RoomEventBus roomEventBus;
  private final StompErrors stompErrors;
  private final SlackNotifier slackNotifier;
  private final UsageEventRecorder usageEvents;
  private final MessageExpiry messageExpiry;
  private final ChatExecutor chatExecutor;
  private final SyncStateProvider syncStates;

  /** 채팅 전용 스레드 풀이 가득 차 거부된 메시지는 실패로 통지하고, 클라이언트 자동 재전송이 재전송 확인 경로로 다시 방송한다. */
  public ChatSendService(
      RoomAccess roomAccess,
      SessionControl sessionControl,
      ChatAdmissionScript admission,
      ProfanityJudge profanityJudge,
      DynamoDbAsyncClient dynamoDb,
      ChatDynamoDbConfig.Properties dynamoDbProperties,
      MessageIds messageIds,
      DisplayNameResolver displayNames,
      RoomEventBus roomEventBus,
      StompErrors stompErrors,
      SlackNotifier slackNotifier,
      UsageEventRecorder usageEvents,
      ChatExecutor chatExecutor,
      MessageExpiry messageExpiry,
      SyncStateProvider syncStates) {
    this.roomAccess = roomAccess;
    this.sessionControl = sessionControl;
    this.admission = admission;
    this.profanityJudge = profanityJudge;
    this.dynamoDb = dynamoDb;
    this.tableName = dynamoDbProperties.tableName();
    this.messageIds = messageIds;
    this.displayNames = displayNames;
    this.roomEventBus = roomEventBus;
    this.stompErrors = stompErrors;
    this.slackNotifier = slackNotifier;
    this.usageEvents = usageEvents;
    this.messageExpiry = messageExpiry;
    this.chatExecutor = chatExecutor;
    this.syncStates = syncStates;
  }

  /**
   * 채팅 한 건을 받는다. 권한 확인과 검증만 호출 스레드에서 하고 바로 돌아간다.
   *
   * <p>참여 권한을 전송마다 다시 본다. 방 담당 인터셉터는 연결의 구독 표만 보는데, 구독 검사와 강퇴가 엇갈리면 강퇴자의 구독이 표에 남는다 — 그런 강퇴자는 여기서
   * {@code kicked}로 거절하고 그 방 연결을 끊는다.
   *
   * <p>검증을 Redis·DynamoDB 호출 전에 끝내므로 검증에 걸린 요청은 도배 수에 들어가지 않고 재전송 확인 키도 저장 항목도 방송도 남기지 않는다. 도배로 거부된
   * 요청도 아무것도 남기지 않고 {@link ChatErrorCode#RATE_LIMITED}로 통지한다. 그 뒤의 실패(Redis 오류·저장 실패·제한 시간
   * 초과·messageId 충돌)는 보낸 세션에 {@link ChatErrorCode#UNAVAILABLE}로 통지한다.
   *
   * @param command 전송 한 건
   * @throws ChatException 검증 실패 — {@link ChatErrorCode#INVALID_REQUEST}(request ID·본문 형식·메시지 종류) ·
   *     {@link ChatErrorCode#EMPTY} · {@link ChatErrorCode#TOO_LONG}
   */
  public void send(SendChatCommand command) {
    try {
      roomAccess.requireMember(command.roomId(), command.userId());
    } catch (RoomAccessException denied) {
      rejectAccess(command, denied);
      return;
    }
    if (command.text() == null) {
      throw new ChatException(ChatErrorCode.INVALID_REQUEST);
    }
    if (command.requestId() == null || !REQUEST_ID.matcher(command.requestId()).matches()) {
      throw new ChatException(ChatErrorCode.INVALID_REQUEST);
    }
    MessageKind kind = MessageKind.fromSend(command.kind());
    if (kind == null || !kind.sendableBy(command.usage().systemAccount())) {
      throw new ChatException(ChatErrorCode.INVALID_REQUEST);
    }
    String text = ChatTextNormalizer.normalize(command.text());
    Optional<SyncState> syncPoint = kind.stored() ? syncPoint(command.roomId()) : Optional.empty();

    admission
        .admit(command.roomId(), command.userId(), command.requestId(), messageIds.next())
        .thenCompose(
            result ->
                switch (result) {
                  case ChatAdmission.Accepted(String messageId) ->
                      deliver(command, kind, messageId, text, syncPoint);
                  case ChatAdmission.Duplicate(String messageId) ->
                      deliver(command, kind, messageId, text, syncPoint);
                  case ChatAdmission.RateLimited() -> rejectFlooding(command);
                })
        .exceptionally(e -> fail(command, null, e));
  }

  /** 전송을 받은 순간의 방 동기화 상태. 없거나 읽기가 실패하면 빈 값 — 채팅 전송은 동기화 상태에 매이지 않는다. */
  private Optional<SyncState> syncPoint(String roomId) {
    try {
      return syncStates.current(roomId);
    } catch (RuntimeException e) {
      log.warn("chat sync point read failed roomId={} cause={}", roomId, e.toString());
      return Optional.empty();
    }
  }

  private CompletableFuture<Void> deliver(
      SendChatCommand command,
      MessageKind kind,
      String messageId,
      String text,
      Optional<SyncState> syncPoint) {
    CompletableFuture<StoredMessage> message =
        kind.stored()
            ? store(command, messageId, text, syncPoint)
            : CompletableFuture.completedFuture(unstored(command, messageId, text));
    return message
        .thenAcceptAsync(m -> broadcast(m, kind), chatExecutor::execute)
        .exceptionally(e -> fail(command, messageId, e));
  }

  /** 저장하지 않는 종류의 원소 — 재전송이어도 같은 messageId·같은 본문이라 다시 방송해도 화면이 한 번만 그린다. */
  private StoredMessage unstored(SendChatCommand command, String messageId, String text) {
    return new StoredMessage(
        command.roomId(),
        messageId,
        command.userId().toString(),
        text,
        command.requestId(),
        profanityJudge.judge(text).wireValue());
  }

  /**
   * 도배 거부 — 보낸 세션에만 통지하고 거부 로그 한 줄을 남긴다. 연결은 그대로 둔다.
   *
   * <p>거부 건은 메시지 저장소에 남지 않으므로 이 로그가 사후 분석의 유일한 기록이다. 본문·닉네임은 싣지 않는다.
   */
  private CompletableFuture<Void> rejectFlooding(SendChatCommand command) {
    log.atInfo()
        .addKeyValue("event", "chat.flood.rejected")
        .addKeyValue("userId", command.userId())
        .addKeyValue("roomId", command.roomId())
        .addKeyValue("clientIp", command.clientIp())
        .addKeyValue("reason", ChatErrorCode.RATE_LIMITED.slug())
        .log("chat flood rejected");
    ProblemDetail problem = ChatErrorCode.RATE_LIMITED.toProblemDetail(RATE_LIMITED_DETAIL);
    problem.setProperty("destination", destination(command));
    problem.setProperty("requestId", command.requestId());
    stompErrors.sendToSession(command.sessionId(), problem);
    return CompletableFuture.completedFuture(null);
  }

  /** 거절을 통지한다. 강퇴자면 통지 뒤 그 방 연결을 끊는다 — 확정 신호는 연결 종료다. */
  private void rejectAccess(SendChatCommand command, RoomAccessException denied) {
    stompErrors.sendToSession(
        command.sessionId(), denied.errorCode(), destination(command), command.requestId());
    if (denied.errorCode() == RoomErrorCode.KICKED) {
      sessionControl.revoke(command.roomId(), command.userId());
    }
  }

  private CompletableFuture<StoredMessage> store(
      SendChatCommand command, String messageId, String text, Optional<SyncState> syncPoint) {
    Map<String, AttributeValue> fields =
        new HashMap<>(
            Map.of(
                "roomId", AttributeValue.fromS(command.roomId()),
                "messageId", AttributeValue.fromS(messageId),
                "userId", AttributeValue.fromS(command.userId().toString()),
                "text", AttributeValue.fromS(text),
                "requestId", AttributeValue.fromS(command.requestId()),
                "moderation", AttributeValue.fromS(profanityJudge.judge(text).wireValue())));
    syncPoint.ifPresent(
        sync -> {
          fields.put(
              "cowatchEpisodeId",
              AttributeValue.fromN(Long.toString(sync.episode().cowatchEpisodeId())));
          fields.put("positionMs", AttributeValue.fromN(Long.toString(sync.positionMs())));
        });
    Map<String, AttributeValue> item = messageExpiry.apply(fields);
    PutItemRequest request =
        PutItemRequest.builder()
            .tableName(tableName)
            .item(item)
            .conditionExpression("attribute_not_exists(messageId)")
            .returnValuesOnConditionCheckFailure(ReturnValuesOnConditionCheckFailure.ALL_OLD)
            .build();

    return dynamoDb
        .putItem(request)
        .thenApply(
            response -> {
              // 새 항목이 저장된 경우에만 — 재전송이 기존 항목으로 끝나면 이미 알렸다.
              slackNotifier.messageStored(command.roomId(), command.usage().systemAccount());
              usageEvents.chatSent(command.usage());
              return StoredMessage.from(item);
            })
        .exceptionallyCompose(
            e -> {
              if (unwrap(e) instanceof ConditionalCheckFailedException conflict
                  && conflict.hasItem()) {
                StoredMessage existing = StoredMessage.from(conflict.item());
                if (existing.userId().equals(command.userId().toString())
                    && existing.requestId().equals(command.requestId())) {
                  return CompletableFuture.completedFuture(existing);
                }
                // 다른 메시지와 messageId가 겹쳤다. 수락을 되돌린 뒤에 실패를 알려야 재전송이 새 messageId를 받고 한 번만 센다.
                log.warn(
                    "chat messageId collision roomId={} userId={} requestId={} messageId={}"
                        + " ownerUserId={}",
                    command.roomId(),
                    command.userId(),
                    command.requestId(),
                    messageId,
                    existing.userId());
                return admission
                    .release(command.roomId(), command.userId(), command.requestId(), messageId)
                    .thenCompose(ignored -> CompletableFuture.failedFuture(e));
              }
              return CompletableFuture.failedFuture(e);
            });
  }

  private void broadcast(StoredMessage message, MessageKind kind) {
    UUID userId = UUID.fromString(message.userId());
    DisplayName name = null;
    try {
      name = displayNames.resolve(message.roomId(), Set.of(userId)).get(userId);
    } catch (RuntimeException e) {
      log.warn(
          "chat nickname lookup failed roomId={} userId={} requestId={} messageId={} cause={}",
          message.roomId(),
          message.userId(),
          message.requestId(),
          message.messageId(),
          e.toString());
    }
    roomEventBus.publish(
        message.roomId(),
        "chat",
        "chat.message",
        new ChatWireElement(
            message.messageId(),
            message.userId(),
            name == null ? null : name.nickname(),
            name == null ? null : name.nicknameCode(),
            message.text(),
            message.requestId(),
            ModerationStatus.CLEAN.wireValue().equals(message.moderation())
                ? null
                : message.moderation(),
            kind.wireValue()));
  }

  /** 본문은 로그에 남기지 않는다 — 채팅 기록은 채팅 로그(FDH-241) 몫이다. */
  private Void fail(SendChatCommand command, String messageId, Throwable e) {
    log.warn(
        "chat send failed roomId={} userId={} requestId={} messageId={} cause={}",
        command.roomId(),
        command.userId(),
        command.requestId(),
        messageId,
        unwrap(e).toString());
    stompErrors.sendToSession(
        command.sessionId(), ChatErrorCode.UNAVAILABLE, destination(command), command.requestId());
    return null;
  }

  private static String destination(SendChatCommand command) {
    return "/app/rooms/" + command.roomId() + "/chat";
  }

  private static Throwable unwrap(Throwable e) {
    return e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
  }

  /**
   * 저장된 항목 — 조건부 저장이 돌려준 기존 항목도 같은 모양이다.
   *
   * @param roomId 방
   * @param messageId messageId
   * @param userId 작성자
   * @param text 정규화된 본문
   * @param requestId 보낸 사람의 {@code x-request-id}
   * @param moderation 처리 상태 와이어 값 — 클린챗 배포 전에 저장된 항목이면 null
   */
  private record StoredMessage(
      String roomId,
      String messageId,
      String userId,
      String text,
      String requestId,
      String moderation) {

    static StoredMessage from(Map<String, AttributeValue> item) {
      AttributeValue moderation = item.get("moderation");
      return new StoredMessage(
          item.get("roomId").s(),
          item.get("messageId").s(),
          item.get("userId").s(),
          item.get("text").s(),
          item.get("requestId").s(),
          moderation == null ? null : moderation.s());
    }
  }
}
