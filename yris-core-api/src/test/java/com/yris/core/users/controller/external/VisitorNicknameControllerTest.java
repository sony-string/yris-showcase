package com.yris.core.users.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.core.common.Language;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.users.nickname.NicknameGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 비회원 기본 이름의 웹 경계 — 요청 언어 판정이 어느 풀로 보내는지와 응답 모양을 본다(SPEC-FDH-392-nickname-api 케이스 1~4).
 *
 * <p>판정 단계별 세부는 {@code RequestLanguagesTest}가, 실제 낱말 풀과 방문자 번호 헤더는 전체 컨텍스트에서만 뜨므로 {@code
 * VisitorNicknameIntegrationTest}가 본다.
 */
@WebMvcTest(VisitorNicknameController.class)
class VisitorNicknameControllerTest {

  private static final String RANDOM = "/v1/visitors/nicknames/random";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private NicknameGenerator nicknameGenerator;

  @Test
  @DisplayName("케이스 1 — Accept-Language가 한국어면 한국어 풀의 이름 하나만 담아 준다")
  void issuesKoreanByAcceptLanguage() {
    given(nicknameGenerator.issue(Language.KO)).willReturn("용감한펭귄");

    assertThat(mvc.get().uri(RANDOM).header(HttpHeaders.ACCEPT_LANGUAGE, "ko-KR,ko;q=0.9"))
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo("{\"nickname\":\"용감한펭귄\"}");
  }

  @Test
  @DisplayName("케이스 2 — Accept-Language가 읽히면 화면 표시 언어와 ?lang=은 보지 않는다 — 지원하지 않는 언어뿐이어도 영어다")
  void acceptLanguageComesFirst() {
    assertThat(
            mvc.get()
                .uri(RANDOM)
                .queryParam("lang", "ko")
                .header(HttpHeaders.ACCEPT_LANGUAGE, "en-US,en;q=0.9")
                .header(YrisHeaders.DISPLAY_LANGUAGE, "ko"))
        .hasStatusOk();
    assertThat(
            mvc.get()
                .uri(RANDOM)
                .queryParam("lang", "ko")
                .header(HttpHeaders.ACCEPT_LANGUAGE, "ja-JP")
                .header(YrisHeaders.DISPLAY_LANGUAGE, "ko"))
        .hasStatusOk();
    verify(nicknameGenerator, times(2)).issue(Language.EN);
  }

  @Test
  @DisplayName("케이스 3 — Accept-Language가 없거나 깨졌으면 화면 표시 언어를, 그것도 없으면 ?lang=을 본다")
  void fallsBackToDisplayLanguageThenLang() {
    assertThat(
            mvc.get()
                .uri(RANDOM)
                .queryParam("lang", "en")
                .header(YrisHeaders.DISPLAY_LANGUAGE, "ko"))
        .hasStatusOk();
    assertThat(
            mvc.get()
                .uri(RANDOM)
                .queryParam("lang", "ko")
                .header(HttpHeaders.ACCEPT_LANGUAGE, "%%%"))
        .hasStatusOk();
    verify(nicknameGenerator, times(2)).issue(Language.KO);
  }

  @Test
  @DisplayName("케이스 4 — 값이 하나도 없거나 화면 표시 언어가 지원하지 않는 언어면 400이 아니라 영어다")
  void defaultsToEnglish() {
    assertThat(mvc.get().uri(RANDOM)).hasStatusOk();
    assertThat(
            mvc.get()
                .uri(RANDOM)
                .queryParam("lang", "ko")
                .header(YrisHeaders.DISPLAY_LANGUAGE, "ja"))
        .hasStatusOk();
    verify(nicknameGenerator, times(2)).issue(Language.EN);
  }
}
