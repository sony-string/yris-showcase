package com.yris.core.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.users.repository.UserProfileRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이름·코드 발급이 실패해도 반쪽 계정이 남지 않는다.
 *
 * <p>발급 실패를 실제로 일으키려면 6자리 난수 공간이 모두 소진돼야 하므로 데이터로는 만들 수 없다 — 충돌 조회만 항상 "이미 있다"로 돌려 재시도 상한을 넘긴다.
 *
 * <p>{@code @MockitoSpyBean}이 컨텍스트 캐시 키를 가르므로 이 클래스는 별도 컨텍스트를 부팅한다 — 그래서 나머지 가입 케이스와 클래스를 분리했다(공유
 * 컨텍스트를 쓰는 형제 클래스들이 이 한 건 때문에 함께 재부팅되지 않도록).
 */
class SignupIssuanceFailureIT extends AuthIntegrationTestSupport {

  @MockitoSpyBean private UserProfileRepository userProfileRepository;

  @Test
  @DisplayName("코드 발급이 상한을 넘기면 계정·프로필·자격 증명·동의 행이 하나도 남지 않는다")
  void rollsBackWhenNicknameCodeCannotBeIssued() {
    given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(true);

    MvcTestResult result = signup(signupTicket(), "privacy-policy=1", "terms=1");

    // 발급 실패는 도메인 오류가 아니라 방어 경로라 500으로 드러난다.
    assertThat(result).hasStatus5xxServerError();
    assertThat(data.countUsers()).isZero();
    assertThat(countProfiles()).isZero();
    assertThat(data.countCredentials()).isZero();
    assertThat(data.countEmailRows()).isZero();
    assertThat(countConsents()).isZero();
  }

  private int countProfiles() {
    return jdbcTemplate.queryForObject("select count(*) from user_profiles", Integer.class);
  }

  private int countConsents() {
    return jdbcTemplate.queryForObject("select count(*) from user_policy_consent", Integer.class);
  }
}
