package com.yris.cowatch.chat.controller.external;

import com.yris.cowatch.chat.dto.api.external.request.ChatRoomSettingRequest;
import com.yris.cowatch.chat.dto.api.external.response.ChatRoomSettingResponse;
import com.yris.cowatch.chat.dto.interdomain.command.UpdateChatRoomSettingCommand;
import com.yris.cowatch.chat.dto.interdomain.query.ChatRoomSettingQuery;
import com.yris.cowatch.chat.dto.interdomain.result.ChatRoomSettingResult;
import com.yris.cowatch.chat.service.ChatRoomSettingService;
import com.yris.cowatch.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 채팅 방 설정 {@code GET}·{@code PUT /v1/rooms/{roomId}/chat-settings}. 조회는 참여자, 저장은 지금 방장만 한다.
 *
 * <p>본문 읽기 실패·검증 실패는 공통 예외 처리가 400 {@code invalid-request}로 바꾼다 — 클린챗 설정과 같다.
 */
@RestController
public class ChatRoomSettingController {

  private final ChatRoomSettingService settingService;

  public ChatRoomSettingController(ChatRoomSettingService settingService) {
    this.settingService = settingService;
  }

  /**
   * 방 설정. 행이 없으면 입장 알림 켬이다.
   *
   * @param userId 로그인 사용자 — 그 방 참여자여야 한다
   * @param roomId 방
   */
  @GetMapping("/v1/rooms/{roomId}/chat-settings")
  public ResponseEntity<ChatRoomSettingResponse> get(
      @AuthenticatedUser UUID userId, @PathVariable String roomId) {
    return ok(settingService.get(new ChatRoomSettingQuery(roomId, userId)));
  }

  /**
   * 방 설정을 저장한다. 멱등 — 같은 값을 다시 보내도 200이다.
   *
   * @param userId 로그인 사용자 — 그 방 지금 방장이어야 한다
   * @param roomId 방
   * @param request {@code {"joinNotice": boolean}}
   * @return 저장한 값
   */
  @PutMapping("/v1/rooms/{roomId}/chat-settings")
  public ResponseEntity<ChatRoomSettingResponse> put(
      @AuthenticatedUser UUID userId,
      @PathVariable String roomId,
      @Valid @RequestBody ChatRoomSettingRequest request) {
    return ok(
        settingService.update(
            new UpdateChatRoomSettingCommand(roomId, userId, request.joinNotice())));
  }

  private static ResponseEntity<ChatRoomSettingResponse> ok(ChatRoomSettingResult result) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new ChatRoomSettingResponse(result.joinNotice()));
  }
}
