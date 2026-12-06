package com.yris.core.users.controller.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.core.common.Language;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.dto.interdomain.result.GuestNicknameResult;
import com.yris.core.users.service.UserProfileService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** 비회원 방 이름 발급의 웹 경계 — 언어 해석과 응답 모양. 요청은 내부 포트로 들어온 것으로 맞춘다. */
@WebMvcTest(GuestNicknameInternalController.class)
class GuestNicknameInternalControllerTest {

  private static final String PATH = "/v1/internal/guest-nicknames";

  /** 내부 포트 기본값 — 가드가 뜨면 이 포트로 온 요청만 내부 컨트롤러에 닿는다. */
  private static final int INTERNAL_PORT = 8081;

  @Autowired private MockMvcTester mvc;

  @MockitoBean private UserProfileService userProfileService;

  private static RequestPostProcessor onInternalPort() {
    return request -> {
      request.setLocalPort(INTERNAL_PORT);
      return request;
    };
  }

  @Test
  @DisplayName("Accept-Language가 한국어면 한국어로 발급하고, 이름과 식별 코드 두 필드만 싣는다")
  void issuesInRequestLanguage() {
    given(userProfileService.issueGuestNickname(new IssueGuestIdentityCommand(Language.KO)))
        .willReturn(new GuestNicknameResult("졸린고양이", "004213"));

    MvcTestResult result =
        mvc.post()
            .uri(PATH)
            .header(HttpHeaders.ACCEPT_LANGUAGE, "ko-KR,ko;q=0.9,en;q=0.8")
            .with(onInternalPort())
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$")
        .asMap()
        .containsOnlyKeys("nickname", "nicknameCode");
    assertThat(result).bodyJson().extractingPath("$.nickname").isEqualTo("졸린고양이");
    assertThat(result).bodyJson().extractingPath("$.nicknameCode").isEqualTo("004213");
  }

  @Test
  @DisplayName("Accept-Language가 없으면 영어로 발급한다")
  void defaultsToEnglish() {
    given(userProfileService.issueGuestNickname(new IssueGuestIdentityCommand(Language.EN)))
        .willReturn(new GuestNicknameResult("SleepyCat", "000001"));

    MvcTestResult result = mvc.post().uri(PATH).with(onInternalPort()).exchange();

    assertThat(result).hasStatusOk();
    then(userProfileService)
        .should()
        .issueGuestNickname(new IssueGuestIdentityCommand(Language.EN));
  }
}
