package com.yris.admin.signupnotify.controller.external;

import com.yris.admin.signupnotify.dto.api.external.request.SignupSlackNotifyRequest;
import com.yris.admin.signupnotify.dto.api.external.response.SignupSlackNotifyResponse;
import com.yris.admin.signupnotify.dto.interdomain.command.ChangeSignupSlackNotifyCommand;
import com.yris.admin.signupnotify.service.SignupSlackNotifyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 회원가입 Slack 알림 스위치 — 조회·켜기·끄기(SPEC-FDH-300 §3). 인증은 다른 어드민 API와 같은 로그인 세션이다. */
@RestController
@RequestMapping("/v1/core-settings/signup-slack-notify")
public class SignupSlackNotifyController {

  private final SignupSlackNotifyService signupSlackNotifyService;

  public SignupSlackNotifyController(SignupSlackNotifyService signupSlackNotifyService) {
    this.signupSlackNotifyService = signupSlackNotifyService;
  }

  @GetMapping
  public SignupSlackNotifyResponse current() {
    return new SignupSlackNotifyResponse(signupSlackNotifyService.current().enabled());
  }

  /** 응답은 바꾼 뒤의 값이다. */
  @PutMapping
  public SignupSlackNotifyResponse change(@RequestBody SignupSlackNotifyRequest request) {
    return new SignupSlackNotifyResponse(
        signupSlackNotifyService
            .change(new ChangeSignupSlackNotifyCommand(request.enabled()))
            .enabled());
  }
}
