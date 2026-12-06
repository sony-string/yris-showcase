package com.yris.core.users;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.security.AuthCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 다른 서비스용 표시 이름 조회를 전체 컨텍스트로 — 인증 필터가 떠 있을 때 무효 토큰이 결과를 바꾸지 않는지, 실제 가입·탈퇴가 결과에 반영되는지.
 *
 * <p>계정은 가입 플로를 태워 만든다 — 프로필 행이 가입 트랜잭션에서 닉네임·코드까지 갖춘 채로 생긴다는 것이 이 조회의 전제다. 요청은 내부 포트로 들어온 것으로 맞춘다.
 * 전체 컨텍스트라 내부 포트 가드가 뜨고, MockMvc 요청의 로컬 포트 기본값(80)으로는 내부 컨트롤러에 닿지 않는다.
 */
class UserProfileInternalIntegrationTest extends AuthIntegrationTestSupport {

  private static final String PATH = "/v1/internal/users/profiles";

  /** 내부 포트 기본값 — 이 테스트는 설정을 덮지 않는다. */
  private static final int INTERNAL_PORT = 8081;

  @Test
  @DisplayName("인증 필터가 떠 있어도 무효 토큰을 실은 요청은 401이 아니라 200이다")
  void ignoresInvalidAuthorization() {
    authenticate(registeredSession());
    String uid = uidOfCurrentUser();

    MvcTestResult result =
        mvc.get()
            .uri(PATH)
            .param("ids", uid)
            .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-valid-token")
            .with(onInternalPort())
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result).bodyJson().extractingPath("$.items[0].userId").isEqualTo(uid);
  }

  @Test
  @DisplayName("가입한 사용자는 조회되고 탈퇴하면 결과에서 빠진다")
  void reflectsSignupAndWithdrawal() {
    Session session = authenticate(registeredSession());
    String uid = uidOfCurrentUser();

    MvcTestResult beforeWithdrawal = query(uid);
    assertThat(beforeWithdrawal).hasStatusOk();
    assertThat(beforeWithdrawal).bodyJson().extractingPath("$.items").asArray().hasSize(1);
    assertThat(beforeWithdrawal).bodyJson().extractingPath("$.items[0].userId").isEqualTo(uid);
    assertThat(beforeWithdrawal)
        .bodyJson()
        .extractingPath("$.items[0].nickname")
        .asString()
        .isNotBlank();
    assertThat(beforeWithdrawal)
        .bodyJson()
        .extractingPath("$.items[0].nicknameCode")
        .asString()
        .matches("^\\d{6}$");

    assertThat(
            mvc.delete()
                .uri("/auth/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
                .cookie(new Cookie(AuthCookies.REFRESH_TOKEN, session.refreshToken())))
        .hasStatus(HttpStatus.NO_CONTENT);

    MvcTestResult afterWithdrawal = query(uid);
    assertThat(afterWithdrawal).hasStatusOk();
    assertThat(afterWithdrawal).bodyJson().extractingPath("$.items").asArray().isEmpty();
  }

  private MvcTestResult query(String ids) {
    return mvc.get().uri(PATH).param("ids", ids).with(onInternalPort()).exchange();
  }

  private String uidOfCurrentUser() {
    long userId = data.activeUserIdOf(GoogleOAuthStub.currentSub());
    return data.userRow(userId).get("uid").toString();
  }

  private static RequestPostProcessor onInternalPort() {
    return request -> {
      request.setLocalPort(INTERNAL_PORT);
      return request;
    };
  }
}
