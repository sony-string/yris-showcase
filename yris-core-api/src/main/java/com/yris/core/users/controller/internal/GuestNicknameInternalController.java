package com.yris.core.users.controller.internal;

import com.yris.core.common.Language;
import com.yris.core.common.web.AcceptLanguages;
import com.yris.core.users.dto.api.internal.response.GuestNicknameInternalResponse;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.dto.interdomain.result.GuestNicknameResult;
import com.yris.core.users.service.UserProfileService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 같이보기 서버용 비회원 방 이름 발급 — 같은 비회원이라도 방마다 다른 이름을 쓰게, 같이보기 서버가 비회원이 처음 들어오는 방마다 한 번 부른다.
 *
 * <p>비회원 토큰 발급과 같은 발급기·같은 언어 규칙이다. 같이보기 서버는 비회원의 입장 요청에 실린 {@code Accept-Language}를 그대로 넘긴다. 저장하지
 * 않는다 — 방마다의 이름은 같이보기 서버가 보관한다. 인증 인자를 두지 않는 이유와 방어는 프로필 조회({@link UserProfileInternalController})와
 * 같다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class GuestNicknameInternalController {

  private final UserProfileService userProfileService;

  @PostMapping("/v1/internal/guest-nicknames")
  public GuestNicknameInternalResponse issue(
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage) {
    Language language = AcceptLanguages.languageOf(acceptLanguage);
    GuestNicknameResult result =
        userProfileService.issueGuestNickname(new IssueGuestIdentityCommand(language));
    // 이름은 싣지 않는다 — 언어만으로 호출 규모와 분포를 본다.
    log.info("users.guest-nicknames.internal language={}", language);
    return new GuestNicknameInternalResponse(result.nickname(), result.nicknameCode());
  }
}
