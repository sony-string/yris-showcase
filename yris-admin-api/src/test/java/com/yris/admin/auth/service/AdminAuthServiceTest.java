package com.yris.admin.auth.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import com.yris.admin.auth.dto.interdomain.command.LoginCommand;
import com.yris.admin.auth.entity.AdminAccount;
import com.yris.admin.auth.exception.InvalidCredentialsException;
import com.yris.admin.auth.repository.AdminAccountRepository;
import com.yris.admin.common.security.PasswordVerifier;
import com.yris.admin.testsupport.AdminAccountFixtures;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 로그인 실패가 한 벌인가.
 *
 * <p>여기서 확인하는 것은 "거절한다"가 아니라 <strong>거절하는 방식이 두 분기에서 같은가</strong>다 — 같은 예외, 같은 문구, 그리고 같은 양의 계산.
 */
@ExtendWith(MockitoExtension.class)
class AdminAuthServiceTest {

  private static final String STORED_HASH = AdminAccountFixtures.KYP.passwordHash();

  @Mock private AdminAccountRepository adminAccountRepository;
  @Mock private PasswordVerifier passwordVerifier;

  @InjectMocks private AdminAuthService adminAuthService;

  @Nested
  @DisplayName("성립")
  class Success {

    @Test
    @DisplayName("저장 해시와 맞으면 그 계정 ID를 돌려준다")
    void returnsAccountId() {
      givenAccount("admin-example", STORED_HASH);
      given(passwordVerifier.matches("secret", STORED_HASH)).willReturn(true);

      assertThat(adminAuthService.authenticate(new LoginCommand("admin-example", "secret")).accountId())
          .isEqualTo("admin-example");
    }

    @Test
    @DisplayName("연속 10회 실패 뒤에도 11회째 정답이면 로그인된다 — 잠금을 두지 않는다")
    void neverLocksOut() {
      givenAccount("admin-example", STORED_HASH);
      given(passwordVerifier.matches("wrong", STORED_HASH)).willReturn(false);
      given(passwordVerifier.matches("secret", STORED_HASH)).willReturn(true);

      for (int attempt = 0; attempt < 10; attempt++) {
        assertThatThrownBy(
                () -> adminAuthService.authenticate(new LoginCommand("admin-example", "wrong")))
            .isInstanceOf(InvalidCredentialsException.class);
      }

      assertThat(adminAuthService.authenticate(new LoginCommand("admin-example", "secret")).accountId())
          .isEqualTo("admin-example");
    }
  }

  @Nested
  @DisplayName("실패의 단일 응답")
  class SingleFailurePath {

    @Test
    @DisplayName("비밀번호가 틀리면 거절한다")
    void rejectsWrongPassword() {
      givenAccount("admin-example", STORED_HASH);
      given(passwordVerifier.matches("wrong", STORED_HASH)).willReturn(false);

      assertThatThrownBy(
              () -> adminAuthService.authenticate(new LoginCommand("admin-example", "wrong")))
          .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    @DisplayName("없는 아이디도 같은 예외·같은 문구로 끝난다")
    void rejectsUnknownAccountIdentically() {
      givenAccount("admin-example", STORED_HASH);
      given(passwordVerifier.matches("wrong", STORED_HASH)).willReturn(false);
      given(adminAccountRepository.findById("nobody")).willReturn(Optional.empty());
      given(passwordVerifier.matches("wrong", AdminAuthService.ABSENT_ACCOUNT_HASH))
          .willReturn(false);

      Throwable known =
          catchThrowable(
              () -> adminAuthService.authenticate(new LoginCommand("admin-example", "wrong")));
      Throwable unknown =
          catchThrowable(() -> adminAuthService.authenticate(new LoginCommand("nobody", "wrong")));

      assertThat(unknown).isInstanceOf(InvalidCredentialsException.class);
      assertThat(unknown.getMessage()).isEqualTo(known.getMessage());
      assertThat(unknown.getClass()).isEqualTo(known.getClass());
    }

    @Test
    @DisplayName("없는 아이디에도 해시 검증을 수행한다 — 조기 반환은 시간차로 실존을 드러낸다")
    void verifiesEvenWhenAccountIsAbsent() {
      given(adminAccountRepository.findById("nobody")).willReturn(Optional.empty());
      given(passwordVerifier.matches("whatever", AdminAuthService.ABSENT_ACCOUNT_HASH))
          .willReturn(false);

      assertThatThrownBy(
              () -> adminAuthService.authenticate(new LoginCommand("nobody", "whatever")))
          .isInstanceOf(InvalidCredentialsException.class);

      then(passwordVerifier)
          .should(times(1))
          .matches("whatever", AdminAuthService.ABSENT_ACCOUNT_HASH);
    }

    @Test
    @DisplayName("더미 해시와 우연히 맞아도 없는 계정으로는 로그인되지 않는다")
    void neverLogsInAsAbsentAccount() {
      given(adminAccountRepository.findById("nobody")).willReturn(Optional.empty());
      given(passwordVerifier.matches("lucky", AdminAuthService.ABSENT_ACCOUNT_HASH))
          .willReturn(true);

      assertThatThrownBy(() -> adminAuthService.authenticate(new LoginCommand("nobody", "lucky")))
          .isInstanceOf(InvalidCredentialsException.class);
    }
  }

  @Test
  @DisplayName("더미 해시의 코스트가 10이다 — 실계정과 반복 횟수가 같아야 시간차가 남지 않는다")
  void absentAccountHashUsesCostTen() {
    Matcher matcher =
        Pattern.compile("^\\$2[aby]\\$(\\d{2})\\$[./A-Za-z0-9]{53}$")
            .matcher(AdminAuthService.ABSENT_ACCOUNT_HASH);

    assertThat(matcher.matches()).isTrue();
    assertThat(matcher.group(1)).isEqualTo("10");
  }

  private void givenAccount(String id, String passwordHash) {
    AdminAccount account = mock(AdminAccount.class);
    given(account.getPasswordHash()).willReturn(passwordHash);
    given(adminAccountRepository.findById(id)).willReturn(Optional.of(account));
  }
}
