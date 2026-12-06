package com.yris.cowatch.chat.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.yris.cowatch.chat.dto.interdomain.query.RecentMessagesQuery;
import com.yris.cowatch.chat.dto.interdomain.result.ChatMessageResult;
import com.yris.cowatch.chat.service.ChatErrorCode;
import com.yris.cowatch.chat.service.ChatException;
import com.yris.cowatch.chat.service.ChatHistoryService;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.testsupport.TestTokens;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** 최근 대화 REST 경계 — 응답 모양과 오류 매핑. */
@WebMvcTest(controllers = ChatMessageController.class)
class ChatMessageControllerTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000001");

  @Autowired private MockMvcTester mvc;
  @MockitoBean private ChatHistoryService historyService;

  @Test
  @DisplayName("최근 대화를 계약 모양으로 준다")
  void returnsRecentMessages() {
    when(historyService.recent(new RecentMessagesQuery(ROOM, USER)))
        .thenReturn(
            List.of(
                new ChatMessageResult(
                    "m_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
                    USER,
                    "민우",
                    "001233",
                    "안녕",
                    "req12345",
                    "profanity",
                    null)));

    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(
            """
            {"messages": [{
              "messageId": "m_0192b3c45d6e7f809a1b2c3d4e5f6a7b",
              "sender": {"userId": "%s", "nickname": "민우", "nicknameCode": "001233"},
              "text": "안녕",
              "requestId": "req12345",
              "moderation": "profanity",
              "kind": null
            }]}
            """
                .formatted(USER));
  }

  @Test
  @DisplayName("응답을 캐시하지 않게 한다")
  void forbidsCaching() {
    when(historyService.recent(new RecentMessagesQuery(ROOM, USER))).thenReturn(List.of());

    assertThat(get()).headers().hasValue("Cache-Control", "no-store");
  }

  @Test
  @DisplayName("참여자가 아니면 403 not-a-member로 응답한다")
  void mapsRoomAccessDenial() {
    when(historyService.recent(new RecentMessagesQuery(ROOM, USER)))
        .thenThrow(new RoomAccessException(RoomErrorCode.NOT_A_MEMBER));

    assertThat(get())
        .hasStatus(HttpStatus.FORBIDDEN)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("not-a-member");
  }

  @Test
  @DisplayName("저장소 조회가 실패하면 503 chat-unavailable로 응답한다")
  void mapsChatUnavailable() {
    when(historyService.recent(new RecentMessagesQuery(ROOM, USER)))
        .thenThrow(new ChatException(ChatErrorCode.UNAVAILABLE));

    assertThat(get())
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("chat-unavailable");
  }

  @Test
  @DisplayName("토큰이 없으면 401 unauthenticated로 응답한다")
  void rejectsMissingToken() {
    assertThat(mvc.get().uri("/v1/rooms/{roomId}/messages", ROOM))
        .hasStatus(HttpStatus.UNAUTHORIZED)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("unauthenticated");
  }

  private MockMvcTester.MockMvcRequestBuilder get() {
    return mvc.get()
        .uri("/v1/rooms/{roomId}/messages", ROOM)
        .header("Authorization", "Bearer " + TestTokens.access(USER));
  }
}
