package com.yris.core.notify.controller.external;

import com.yris.core.notify.dto.api.external.request.NotifySignupRequest;
import com.yris.core.notify.dto.interdomain.command.NotifySignupCommand;
import com.yris.core.notify.service.NotifySignupService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 같이보기 알림 신청 경계 — FDH-26이 소유하는 유일한 사용자 쓰기 경로(FR-8 · ARCH §6 LD-4).
 *
 * <p>인증이 없다 — 비로그인 신청이 계약이다(US-4.2·4.3). auth 필터가 도착해도 이 경로는 공개로 남는다.
 *
 * <p>응답이 <strong>202 본문 없음 균일</strong>인 이유: 신규·중복을 갈라 응답하는 순간 이메일 존재 여부가 새어 나간다(enumeration). 200이
 * 아니라 202인 것은 "접수"이지 "발송 보장"이 아니기 때문이다 — 발송은 수동·후속이다(ARCH §4.7).
 */
@RestController
public class NotifySignupController {

  /** 서버 고정 목적 값. 요청 본문에서 받지 않는다 — 클라이언트가 실어 보내도 무시된다(ARCH §6 LD-14). */
  private static final String PURPOSE_COWATCH = "cowatch";

  private final NotifySignupService notifySignupService;

  public NotifySignupController(NotifySignupService notifySignupService) {
    this.notifySignupService = notifySignupService;
  }

  /**
   * 알림 신청을 접수한다.
   *
   * @param request 이메일 1개. 형식 위반은 이 지점에서 400 ProblemDetail로 끊긴다(저장 없음).
   */
  @PostMapping("/v1/notify-signups")
  @ResponseStatus(HttpStatus.ACCEPTED)
  void signup(@RequestBody @Valid NotifySignupRequest request) {
    notifySignupService.signup(new NotifySignupCommand(PURPOSE_COWATCH, request.email()));
  }
}
