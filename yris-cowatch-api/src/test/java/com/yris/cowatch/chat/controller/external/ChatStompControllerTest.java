package com.yris.cowatch.chat.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.chat.dto.interdomain.command.SendChatCommand;
import com.yris.cowatch.chat.service.ChatErrorCode;
import com.yris.cowatch.chat.service.ChatException;
import com.yris.cowatch.chat.service.ChatSendService;
import com.yris.cowatch.chat.service.MessageKind;
import com.yris.cowatch.common.web.StompErrors;
import java.security.Principal;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.json.JsonMapper;

/** 채팅 전송 본문 읽기와 거부 통지 — 예외 종류마다 보낸 세션에 어떤 오류를 알리는지. */
class ChatStompControllerTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String SESSION = "session-1";
  private static final String DESTINATION = "/app/rooms/" + ROOM + "/chat";
  private static final Principal USER = () -> "00000000-0000-7000-8000-000000000001";

  private final StompErrors stompErrors = mock(StompErrors.class);
  private final ChatSendService sendService = mock(ChatSendService.class);
  private final ChatStompController controller = new ChatStompController(sendService, stompErrors);

  @ParameterizedTest(name = "본문 {0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "{\"text\":\"안녕\"}|CHAT",
        "{\"text\":\"안녕\",\"kind\":null}|CHAT",
        "{\"text\":\"안녕\",\"kind\":\"notice\"}|NOTICE",
        "{\"text\":\"안녕\",\"kind\":\"join\"}|JOIN",
        "{\"text\":\"안녕\",\"kind\":\"x\"}|",
        "{\"text\":\"안녕\",\"kind\":\"chat\"}|",
        "{\"text\":\"안녕\",\"kind\":1}|",
        "{\"text\":\"안녕\",\"kind\":[\"notice\"]}|"
      })
  @DisplayName(
      "FDH-352 케이스 1·3·4 — kind는 없거나 null이면 일반 채팅, 아는 값이면 그 종류, 문자열이 아니거나 모르는 값이면 모르는 종류로 넘긴다")
  void readsKind(String body, MessageKind expected) {
    controller.send(
        ROOM, USER, SESSION, "req12345", JsonMapper.builder().build().readTree(body), Map.of());

    ArgumentCaptor<SendChatCommand> command = ArgumentCaptor.forClass(SendChatCommand.class);
    verify(sendService).send(command.capture());
    assertThat(MessageKind.fromSend(command.getValue().kind())).isEqualTo(expected);
  }

  @Test
  @DisplayName("채팅 거부는 그 오류 코드로 알린다")
  void forwardsChatRejection() {
    controller.reject(new ChatException(ChatErrorCode.EMPTY), ROOM, USER, SESSION, "req12345");

    verify(stompErrors).sendToSession(SESSION, ChatErrorCode.EMPTY, DESTINATION, "req12345");
  }

  @Test
  @DisplayName("본문 변환 실패는 chat-invalid-request로 알린다")
  void mapsConversionFailure() {
    controller.reject(new MessageConversionException("not json"), ROOM, USER, SESSION, null);

    verify(stompErrors).sendToSession(SESSION, ChatErrorCode.INVALID_REQUEST, DESTINATION, null);
  }

  @Test
  @DisplayName("방 판정의 저장소 장애는 chat-unavailable로 알린다")
  void mapsDataAccessFailure() {
    controller.reject(new QueryTimeoutException("redis"), ROOM, USER, SESSION, "req12345");

    verify(stompErrors).sendToSession(SESSION, ChatErrorCode.UNAVAILABLE, DESTINATION, "req12345");
  }

  @Test
  @DisplayName("트랜잭션을 열지 못한 방 판정도 chat-unavailable로 알린다")
  void mapsTransactionFailure() {
    controller.reject(
        new CannotCreateTransactionException("no connection"), ROOM, USER, SESSION, "req12345");

    verify(stompErrors).sendToSession(SESSION, ChatErrorCode.UNAVAILABLE, DESTINATION, "req12345");
  }
}
