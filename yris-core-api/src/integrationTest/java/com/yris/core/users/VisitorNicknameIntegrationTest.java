package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 비회원 기본 이름의 실제 배선 — 기동 때 금칙어 판정을 통과한 낱말 풀과 방문자 번호 필터까지 탄다(SPEC-FDH-392-nickname-api 케이스 9·10).
 *
 * <p>인증 배선이 필요 없지만 {@link AuthIntegrationTestSupport}를 상속한다 — 같은 설정을 쓰는 통합 테스트들과 컨텍스트를 같이 써서 앱이 한 번
 * 더 부팅되지 않게 하기 위해서다.
 */
class VisitorNicknameIntegrationTest extends AuthIntegrationTestSupport {

  private static final String RANDOM = "/v1/visitors/nicknames/random";
  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";

  @Test
  @DisplayName("케이스 9 — 토큰·쿠키 없이 Accept-Language가 한국어면 한글 이름과 새 방문자 번호를 헤더·쿠키로 준다")
  void issuesKoreanNameWithVisitorId() {
    MvcTestResult result =
        mvc.get().uri(RANDOM).header(HttpHeaders.ACCEPT_LANGUAGE, "ko-KR,ko;q=0.9").exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.nickname").asString().matches("[가-힣]{1,20}");
    String visitorId = result.getResponse().getHeader(VISITOR_HEADER);
    assertThat(visitorId).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
        .anyMatch(cookie -> cookie.startsWith(VisitorCookies.NAME + "=" + visitorId + ";"));
  }

  @Test
  @DisplayName("케이스 10 — 언어를 정할 값이 없으면 영어 이름이다")
  void issuesEnglishNameWithoutLanguage() {
    MvcTestResult result = mvc.get().uri(RANDOM).exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.nickname").asString().matches("[A-Za-z]{1,20}");
  }
}
