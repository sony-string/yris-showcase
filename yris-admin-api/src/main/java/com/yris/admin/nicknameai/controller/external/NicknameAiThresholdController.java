package com.yris.admin.nicknameai.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.nicknameai.dto.api.external.request.NicknameAiThresholdsRequest;
import com.yris.admin.nicknameai.dto.api.external.response.NicknameAiThresholdsResponse;
import com.yris.admin.nicknameai.dto.api.external.response.NicknameAiThresholdsResponse.Threshold;
import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiThresholdsCommand;
import com.yris.admin.nicknameai.dto.interdomain.result.NicknameAiThresholdsResult;
import com.yris.admin.nicknameai.service.NicknameAiThresholdService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 닉네임 AI 질문별 차단 기준값 — 조회·변경의 HTTP 경계. 인증은 다른 어드민 API 와 같은 로그인 세션이다(권한 등급 없음).
 *
 * <p><strong>PUT 은 JSON 본문만 받는다</strong>({@code NicknameReviewController}와 같다 — 폼 전송 경로를 닫는다). 세 칸은
 * 원문 노드 그대로 service 로 넘긴다. 행위자는 본문이 아니라 세션에서 온다.
 *
 * <p>Redis 실패 503 은 service 가 슬러그로 내고, 기록 DB 실패 503 은 같은 패키지에 걸린 {@link NicknameAiUpstreamAdvice}가
 * 맡는다.
 */
@RestController
@RequestMapping("/v1/nickname-ai/thresholds")
public class NicknameAiThresholdController {

  private final NicknameAiThresholdService nicknameAiThresholdService;

  public NicknameAiThresholdController(NicknameAiThresholdService nicknameAiThresholdService) {
    this.nicknameAiThresholdService = nicknameAiThresholdService;
  }

  /** 지금 적용되는 세 값 — 설정되지 않은 칸은 기본값이고 {@code configured}가 거짓이다. */
  @GetMapping
  public NicknameAiThresholdsResponse current() {
    return toResponse(nicknameAiThresholdService.current());
  }

  /** 세 값을 한꺼번에 바꾼다 — 응답은 조회와 같은 모양의 바뀐 상태다. */
  @PutMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public NicknameAiThresholdsResponse change(
      @RequestBody NicknameAiThresholdsRequest request, @AuthenticatedAdmin String actorName) {
    return toResponse(
        nicknameAiThresholdService.change(
            new ChangeNicknameAiThresholdsCommand(
                request.inappropriate(), request.political(), request.impersonation(), actorName)));
  }

  private static NicknameAiThresholdsResponse toResponse(NicknameAiThresholdsResult result) {
    return new NicknameAiThresholdsResponse(
        toResponse(result.inappropriate()),
        toResponse(result.political()),
        toResponse(result.impersonation()),
        result.defaultValue(),
        result.updatedAt(),
        result.updatedBy());
  }

  private static Threshold toResponse(NicknameAiThresholdsResult.Threshold threshold) {
    return new Threshold(threshold.value(), threshold.configured());
  }
}
