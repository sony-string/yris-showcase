package com.yris.core.auth.controller.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.auth.dto.interdomain.command.SystemAccountRefreshTokenCommand;
import com.yris.core.auth.dto.interdomain.result.SystemAccountRefreshTokenResult;
import com.yris.core.auth.service.SystemAccountTokenService;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 시스템 계정 첫 RT 경로의 웹 경계 — {@code uid} 정식 표기 검사와 결과를 응답 모양으로 옮기는 조립 (SPEC-FDH-336-core-be 케이스 4).
 *
 * <p>계정 판정·발급은 서비스 몫이라 목으로 둔다. 요청은 내부 포트로 들어온 것으로 맞춘다 — 내부 포트 가드가 이 슬라이스에 뜨든 안 뜨든 결과가 같게 하려는 것이다.
 */
@WebMvcTest(SystemAccountTokenInternalController.class)
class SystemAccountTokenInternalControllerTest {

  private static final String PATH = "/v1/internal/system-accounts/{uid}/refresh-tokens";

  /** 내부 포트 기본값 — 가드가 뜨면 이 포트로 온 요청만 내부 컨트롤러에 닿는다. */
  private static final int INTERNAL_PORT = 8081;

  private static final UUID SYSTEM_UID = UUID.fromString("0199a4e7-7a3b-7c4d-8e5f-60718293a4b5");

  private static final String INVALID_UID_DETAIL = "uid는 UUID 정식 표기여야 합니다.";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private SystemAccountTokenService systemAccountTokenService;

  @ParameterizedTest(name = "[{index}] uid={0}")
  @ValueSource(strings = {"abc", "1-1-1-1-1", "0199a4e7-7a3b-7c4d-8e5f-60718293a4bg"})
  @DisplayName("FDH-339 케이스 4 — UUID가 아니거나 비정규 표기면 400 invalid-request이고 고정 문구만 싣고 서비스를 부르지 않는다")
  void rejectsNonCanonicalUid(String uid) {
    MvcTestResult result = post(uid);

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo(INVALID_UID_DETAIL);
    then(systemAccountTokenService).should(never()).issue(any());
  }

  @Test
  @DisplayName("FDH-339 케이스 4 — 대문자 정식 표기는 같은 계정으로 해석해 200이고 본문은 refreshToken·expiresAt 둘뿐이다")
  void acceptsUpperCaseCanonicalUid() {
    given(systemAccountTokenService.issue(any()))
        .willReturn(
            new SystemAccountRefreshTokenResult("rt-value", Instant.parse("2026-11-06T03:00:00Z")));

    MvcTestResult result = post(SYSTEM_UID.toString().toUpperCase(Locale.ROOT));

    assertThat(result).hasStatusOk();
    assertThat(result)
        .bodyJson()
        .extractingPath("$")
        .asMap()
        .containsOnlyKeys("refreshToken", "expiresAt");
    assertThat(result).bodyJson().extractingPath("$.refreshToken").isEqualTo("rt-value");
    assertThat(result).bodyJson().extractingPath("$.expiresAt").isEqualTo("2026-11-06T03:00:00Z");

    ArgumentCaptor<SystemAccountRefreshTokenCommand> command =
        ArgumentCaptor.forClass(SystemAccountRefreshTokenCommand.class);
    then(systemAccountTokenService).should().issue(command.capture());
    assertThat(command.getValue().uid()).isEqualTo(SYSTEM_UID);
  }

  private MvcTestResult post(String uid) {
    return mvc.post().uri(PATH, uid).with(onInternalPort()).exchange();
  }

  private static RequestPostProcessor onInternalPort() {
    return request -> {
      request.setLocalPort(INTERNAL_PORT);
      return request;
    };
  }
}
