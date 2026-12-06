package com.yris.core.users.controller.external;

import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.users.dto.api.external.response.UserProfileResponse;
import com.yris.core.users.dto.interdomain.query.UserProfileQuery;
import com.yris.core.users.dto.interdomain.result.UserProfileResult;
import com.yris.core.users.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 표시 조회 — 닉네임·식별 코드·이메일만 준다(auth.md FE 공통 규칙의 서버측).
 *
 * <p>경로가 {@code /v1}인 것은 인증 쿠키를 발급·소비하지 않기 때문이다(D-36 판단 규칙) — AT는 헤더로 온다.
 */
@RestController
@RequestMapping("/v1/users")
@RequiredArgsConstructor
public class UserController {

  private final UserService userService;

  @GetMapping("/me")
  public UserProfileResponse getMyProfile(@AuthenticatedUser Long userId) {
    UserProfileResult result = userService.getProfile(new UserProfileQuery(userId));
    return UserProfileResponse.from(result.nickname(), result.nicknameCode(), result.email());
  }
}
