package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.dto.interdomain.command.ReportMessageCommand;
import com.yris.cowatch.chat.entity.ChatReportLimit;
import com.yris.cowatch.chat.repository.ChatReportLimitRepository;
import com.yris.cowatch.chat.repository.ChatReportRepository;
import com.yris.cowatch.chat.service.ChatReportRequestParser.Parsed;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;

/**
 * 채팅 메시지 신고 — 거부 → 중복 무시 → 한도 초과 → 접수 순서로 판정하고, 앞에서 걸리면 뒤로 가지 않는다.
 *
 * <p>처리 구분과 관계없이 사용자 응답은 같다. 신고자가 결과를 보고 우회하지 못하게 하려는 것이다 — 구분은 로그에만 남는다. 실시간 발행·STOMP 송신을 하지 않고 채팅
 * 전용 스레드 풀도 쓰지 않는다. 신고가 몰려도 채팅 전달 경로에 닿지 않게 HTTP 요청 스레드에서만 돈다.
 *
 * <p>트랜잭션은 문 단위 자동 커밋이다. 잠금이 없어 여러 문을 묶어도 막는 경합이 없고, 같은 신고의 동시 요청은 UNIQUE 제약이 하나로 거른다. 같은 신고자의 병렬
 * 요청이 세기와 저장 사이에 끼어 한도를 조금 넘는 것은 받아들인다.
 */
@Slf4j
@Service
public class ChatReportService {

  static final String INVALID_REQUEST = "invalid-request";
  static final String MESSAGE_NOT_FOUND = "message-not-found";
  static final String OWN_MESSAGE = "own-message";

  /**
   * 신고 로그 — 이벤트·필드 이름은 임시다. 채팅 로그 규약(FDH-241)이 정해지면 그쪽 이름으로 바꾼다. 키-값은 SLF4J로만 싣고, 최상위 JSON 필드로 펼치는
   * 구조화 로그 설정은 공통 기반(room-core) 몫이다. IP는 어느 줄에도 싣지 않는다.
   */
  static final String LOG_EVENT = "chat.report";

  static final String LOG_MESSAGE = "chat report";

  private final RoomAccess roomAccess;
  private final DynamoDbAsyncClient dynamoDb;
  private final String tableName;
  private final ChatReportRepository reports;
  private final ChatReportLimitRepository limits;
  private final TransactionTemplate transaction;

  public ChatReportService(
      RoomAccess roomAccess,
      DynamoDbAsyncClient dynamoDb,
      ChatDynamoDbConfig.Properties dynamoDbProperties,
      ChatReportRepository reports,
      ChatReportLimitRepository limits,
      TransactionTemplate transaction) {
    this.roomAccess = roomAccess;
    this.dynamoDb = dynamoDb;
    this.tableName = dynamoDbProperties.tableName();
    this.reports = reports;
    this.limits = limits;
    this.transaction = transaction;
  }

  /**
   * 신고를 처리한다.
   *
   * @param command 방·메시지·신고자·본문
   * @return 처리 구분 — 로그와 {@code stub} 헤더에만 쓴다
   * @throws ChatException RDS·DynamoDB·Redis 호출이 실패하거나 설정 행이 없으면 {@link ChatErrorCode#UNAVAILABLE}
   */
  public Result report(ReportMessageCommand command) {
    try {
      return decide(command);
    } catch (DataAccessException | CompletionException e) {
      log.error(
          "chat report failed roomId={} reporterUserId={}",
          command.roomId(),
          command.reporterUserId(),
          e);
      throw new ChatException(ChatErrorCode.UNAVAILABLE);
    }
  }

  private Result decide(ReportMessageCommand command) {
    Optional<Parsed> parsed = ChatReportRequestParser.parse(command.messageId(), command.body());
    if (parsed.isEmpty()) {
      return finish(command, ReportOutcome.REJECTED, INVALID_REQUEST);
    }
    try {
      roomAccess.requireMember(command.roomId(), command.reporterUserId());
    } catch (RoomAccessException e) {
      return finish(command, ReportOutcome.REJECTED, e.errorCode().slug());
    }

    Map<String, AttributeValue> message = findMessage(command.roomId(), command.messageId());
    UUID author = isJoin(message) ? null : authorOf(command, message);
    if (author == null) {
      return finish(command, ReportOutcome.REJECTED, MESSAGE_NOT_FOUND);
    }
    if (author.equals(command.reporterUserId())) {
      return finish(command, ReportOutcome.REJECTED, OWN_MESSAGE);
    }

    if (reports.existsByMessageIdAndReporterUserId(command.messageId(), command.reporterUserId())) {
      return finish(command, ReportOutcome.DUPLICATE, null);
    }
    ChatReportLimit limit = limits.findById(ChatReportLimit.ID).orElse(null);
    if (limit == null) {
      log.error("chat report limit row missing — restore the default row of chat_report_limit");
      throw new ChatException(ChatErrorCode.UNAVAILABLE);
    }
    long recent =
        reports.countByReporterUserIdAndCreatedAtAfter(
            command.reporterUserId(), Instant.now().minusMillis(limit.getWindowMs()));
    if (recent >= limit.getMaxCount()) {
      return finish(command, ReportOutcome.RATE_LIMITED, null);
    }

    Parsed request = parsed.get();
    Integer inserted =
        transaction.execute(
            status ->
                reports.insertIgnoringDuplicate(
                    command.roomId(),
                    command.messageId(),
                    author,
                    command.reporterUserId(),
                    request.reason().name(),
                    request.reasonText()));
    if (inserted == null || inserted == 0) {
      return finish(command, ReportOutcome.DUPLICATE, null);
    }
    // 접수 로그는 저장 뒤에 쓴다 — 저장되지 않은 신고가 대시보드에 보이지 않게.
    AttributeValue text = message.get("text");
    log.atInfo()
        .addKeyValue("event", LOG_EVENT)
        .addKeyValue("outcome", ReportOutcome.ACCEPTED.value())
        .addKeyValue("roomId", command.roomId())
        .addKeyValue("messageId", command.messageId())
        .addKeyValue("messageText", text == null ? null : text.s())
        .addKeyValue("reportedUserId", author)
        .addKeyValue("reason", request.reason().name())
        .addKeyValue("reasonText", request.reasonText())
        .addKeyValue("reporterUserId", command.reporterUserId())
        .log(LOG_MESSAGE);
    return new Result(ReportOutcome.ACCEPTED, null);
  }

  /** 접수가 아닌 처리 구분으로 끝낸다 — 그 자리에서 로그 한 줄을 쓴다. 메시지·본문은 싣지 않는다. */
  private static Result finish(
      ReportMessageCommand command, ReportOutcome outcome, String rejectReason) {
    LoggingEventBuilder event =
        log.atInfo().addKeyValue("event", LOG_EVENT).addKeyValue("outcome", outcome.value());
    if (rejectReason != null) {
      event = event.addKeyValue("rejectReason", rejectReason);
    }
    event
        .addKeyValue("roomId", command.roomId())
        .addKeyValue("reporterUserId", command.reporterUserId())
        .log(LOG_MESSAGE);
    return new Result(outcome, rejectReason);
  }

  /** 강한 일관성 GetItem — 방금 저장된 메시지도 신고할 수 있게. 다른 방의 messageId는 키가 달라 없음으로 온다. */
  private Map<String, AttributeValue> findMessage(String roomId, String messageId) {
    GetItemResponse response =
        dynamoDb
            .getItem(
                GetItemRequest.builder()
                    .tableName(tableName)
                    .key(
                        Map.of(
                            "roomId", AttributeValue.fromS(roomId),
                            "messageId", AttributeValue.fromS(messageId)))
                    .consistentRead(true)
                    .projectionExpression("userId, #t, #k")
                    .expressionAttributeNames(Map.of("#t", "text", "#k", "kind"))
                    .build())
            .join();
    return response.hasItem() ? response.item() : Map.of();
  }

  /** 입장 항목(FDH-352)인지 — 사람이 쓴 메시지가 아니라 없는 대상과 같이 거부한다. */
  private static boolean isJoin(Map<String, AttributeValue> message) {
    AttributeValue kind = message.get("kind");
    return kind != null && MessageKind.JOIN.wireValue().equals(kind.s());
  }

  /** 작성자 UID. 항목이 없거나 작성자가 없거나 UUID가 아니면 null. */
  private static UUID authorOf(ReportMessageCommand command, Map<String, AttributeValue> message) {
    if (message.isEmpty()) {
      return null;
    }
    AttributeValue userId = message.get("userId");
    try {
      return UUID.fromString(userId.s());
    } catch (RuntimeException e) {
      log.warn(
          "chat report target has no valid author roomId={} messageId={}",
          command.roomId(),
          command.messageId());
      return null;
    }
  }

  /**
   * 처리 결과.
   *
   * @param outcome 처리 구분
   * @param rejectReason 거부 사유 — 거부일 때만
   */
  public record Result(ReportOutcome outcome, String rejectReason) {

    /** {@code stub} 헤더 값 — 거부면 콜론 뒤에 거부 사유를 붙인다(예: {@code rejected:own-message}). */
    public String headerValue() {
      return rejectReason == null ? outcome.value() : outcome.value() + ":" + rejectReason;
    }
  }
}
