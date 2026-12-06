package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.chat.dto.interdomain.command.ReportMessageCommand;
import com.yris.cowatch.chat.repository.ChatReportLimitRepository;
import com.yris.cowatch.chat.repository.ChatReportRepository;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.room.RoomAccess;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;

/**
 * 케이스 38 — RDS 장애. 공유 PostgreSQL 컨테이너를 세우면 다른 테스트가 함께 깨지므로 리포지토리 예외로 대신한다. 입장 항목 거부(FDH-352)도 본다.
 */
class ChatReportServiceTest {

  private static final UUID REPORTER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID AUTHOR = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String MESSAGE = "m_0192b3c4d5e67a8b9c0d1e2f3a4b5c6d";

  private final DynamoDbAsyncClient dynamoDb = mock(DynamoDbAsyncClient.class);
  private final ChatReportRepository reports = mock(ChatReportRepository.class);
  private final ChatReportService service =
      new ChatReportService(
          mock(RoomAccess.class),
          dynamoDb,
          new ChatDynamoDbConfig.Properties("ap-northeast-2", null, "chat"),
          reports,
          mock(ChatReportLimitRepository.class),
          mock(TransactionTemplate.class));

  @Test
  @DisplayName("RDS 호출이 실패하면 chat-unavailable로 알린다")
  void failsWhenDatabaseFails() {
    when(dynamoDb.getItem(any(GetItemRequest.class)))
        .thenReturn(
            CompletableFuture.completedFuture(
                GetItemResponse.builder()
                    .item(
                        Map.of(
                            "userId", AttributeValue.fromS(AUTHOR.toString()),
                            "text", AttributeValue.fromS("본문")))
                    .build()));
    when(reports.existsByMessageIdAndReporterUserId(anyString(), any()))
        .thenThrow(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(
            () ->
                service.report(
                    new ReportMessageCommand(
                        "r_room", MESSAGE, REPORTER, "{\"reason\":\"ABUSE\"}")))
        .isInstanceOfSatisfying(
            ChatException.class,
            e -> assertThat(e.errorCode()).isEqualTo(ChatErrorCode.UNAVAILABLE));
  }

  @Test
  @DisplayName("FDH-352 케이스 16 — 입장 항목이면 message-not-found로 거부하고 신고 행을 보지 않는다")
  void rejectsJoinItem() {
    when(dynamoDb.getItem(any(GetItemRequest.class)))
        .thenReturn(
            CompletableFuture.completedFuture(
                GetItemResponse.builder()
                    .item(
                        Map.of(
                            "userId", AttributeValue.fromS(AUTHOR.toString()),
                            "kind", AttributeValue.fromS("join")))
                    .build()));

    ChatReportService.Result result =
        service.report(
            new ReportMessageCommand("r_room", MESSAGE, REPORTER, "{\"reason\":\"ABUSE\"}"));

    assertThat(result.rejectReason()).isEqualTo("message-not-found");
    verifyNoInteractions(reports);
  }
}
