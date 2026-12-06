package com.yris.cowatch.chat.controller.external;

import com.yris.cowatch.chat.dto.api.external.request.CleanbotSettingRequest;
import com.yris.cowatch.chat.dto.api.external.response.CleanbotSettingResponse;
import com.yris.cowatch.chat.dto.interdomain.command.UpdateCleanbotSettingCommand;
import com.yris.cowatch.chat.dto.interdomain.query.CleanbotSettingQuery;
import com.yris.cowatch.chat.dto.interdomain.result.CleanbotSettingResult;
import com.yris.cowatch.chat.service.CleanbotSettingService;
import com.yris.cowatch.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 클린챗 설정 {@code GET}·{@code PUT /v1/chat/settings/cleanbot}. 방과 무관한 계정 단위라 방 참여 여부를 보지 않는다.
 *
 * <p>본문 읽기 실패·검증 실패는 공통 예외 처리가 400 {@code invalid-request}로 바꾼다 — {@code detail}에 입력값을 싣지 않는다.
 */
@RestController
public class CleanbotSettingController {

  private final CleanbotSettingService settingService;

  public CleanbotSettingController(CleanbotSettingService settingService) {
    this.settingService = settingService;
  }

  /**
   * 내 설정. 행이 없으면 켜짐이다.
   *
   * @param userId 로그인 사용자
   */
  @GetMapping("/v1/chat/settings/cleanbot")
  public ResponseEntity<CleanbotSettingResponse> get(@AuthenticatedUser UUID userId) {
    return ok(settingService.get(new CleanbotSettingQuery(userId)));
  }

  /**
   * 내 설정을 저장한다. 멱등 — 같은 값을 다시 보내도 200이다.
   *
   * @param userId 로그인 사용자
   * @param request {@code {"enabled": boolean}}
   * @return 저장한 값
   */
  @PutMapping("/v1/chat/settings/cleanbot")
  public ResponseEntity<CleanbotSettingResponse> put(
      @AuthenticatedUser UUID userId, @Valid @RequestBody CleanbotSettingRequest request) {
    return ok(settingService.update(new UpdateCleanbotSettingCommand(userId, request.enabled())));
  }

  private static ResponseEntity<CleanbotSettingResponse> ok(CleanbotSettingResult result) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(new CleanbotSettingResponse(result.enabled()));
  }
}
