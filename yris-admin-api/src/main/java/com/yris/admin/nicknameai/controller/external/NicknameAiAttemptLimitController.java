package com.yris.admin.nicknameai.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.nicknameai.dto.api.external.request.NicknameAiAttemptLimitRequest;
import com.yris.admin.nicknameai.dto.api.external.response.NicknameAiAttemptLimitResponse;
import com.yris.admin.nicknameai.dto.api.external.response.NicknameAiAttemptLimitResponse.DefaultValue;
import com.yris.admin.nicknameai.dto.api.external.response.NicknameAiAttemptLimitResponse.Setting;
import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiAttemptLimitCommand;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiAttemptLimitResult;
import com.yris.admin.nicknameai.service.NicknameAiAttemptLimitService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 닉네임 거절 시도 한도 — 조회·변경의 HTTP 경계. 인증은 다른 어드민 API 와 같은 로그인 세션이다(권한 등급 없음).
 *
 * <p><strong>PUT 은 JSON 본문만 받는다</strong>({@link NicknameAiThresholdController}와 같다). 두 칸은 원문 노드 그대로
 * service 로 넘긴다. 행위자는 본문이 아니라 세션에서 온다.
 *
 * <p>Redis 실패 503 은 service 가 슬러그로 내고, 기록 DB 실패 503 은 같은 패키지에 걸린 {@link NicknameAiUpstreamAdvice}가
 * 맡는다.
 */
@RestController
@RequestMapping("/v1/nickname-ai/attempt-limit")
public class NicknameAiAttemptLimitController {

  private final NicknameAiAttemptLimitService nicknameAiAttemptLimitService;

  public NicknameAiAttemptLimitController(
      NicknameAiAttemptLimitService nicknameAiAttemptLimitService) {
    this.nicknameAiAttemptLimitService = nicknameAiAttemptLimitService;
  }

  /** 지금 적용되는 두 값 — 설정되지 않은 칸은 기본값이고 {@code configured}가 거짓이다. */
  @GetMapping
  public NicknameAiAttemptLimitResponse current() {
    return toResponse(nicknameAiAttemptLimitService.current());
  }

  /** 두 값을 한꺼번에 바꾼다 — 응답은 조회와 같은 모양의 바뀐 상태다. */
  @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public NicknameAiAttemptLimitResponse change(
      @RequestBody NicknameAiAttemptLimitRequest request, @AuthenticatedAdmin String actorName) {
    return toResponse(
        nicknameAiAttemptLimitService.change(
            new ChangeNicknameAiAttemptLimitCommand(
                request.maxRejections(), request.windowMinutes(), actorName)));
  }

  private static NicknameAiAttemptLimitResponse toResponse(NicknameAiAttemptLimitResult result) {
    return new NicknameAiAttemptLimitResponse(
        toResponse(result.maxRejections()),
        toResponse(result.windowMinutes()),
        new DefaultValue(
            result.defaultValue().maxRejections(), result.defaultValue().windowMinutes()),
        result.updatedAt(),
        result.updatedBy());
  }

  private static Setting toResponse(NicknameAiAttemptLimitResult.Setting setting) {
    return new Setting(setting.value(), setting.configured());
  }
}
