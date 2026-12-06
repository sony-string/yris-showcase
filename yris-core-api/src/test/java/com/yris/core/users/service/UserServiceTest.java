package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.core.common.AuthProvider;
import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.dto.interdomain.command.RegisterAccountCommand;
import com.yris.core.users.dto.interdomain.command.SyncProfileCommand;
import com.yris.core.users.dto.interdomain.query.UserProfileQuery;
import com.yris.core.users.dto.interdomain.result.UserProfileResult;
import com.yris.core.users.entity.Credential;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserEmail;
import com.yris.core.users.entity.UserProfile;
import com.yris.core.users.repository.CredentialRepository;
import com.yris.core.users.repository.UserEmailRepository;
import com.yris.core.users.repository.UserProfileRepository;
import com.yris.core.users.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 계정의 이메일 경로 — 가입의 행 생성, 로그인 동기화의 세 갈래(같은 주소·다른 주소·현재 행 없음), 내 정보 조회의 불변식 검사가 요점이다.
 *
 * <p>엔티티는 진짜로 만들어 상태를 확인하고 DB를 만지는 저장소만 mock한다 — 동기화의 계약은 "무엇을 저장했나"보다 "기존 행이 어떻게 바뀌었나"다.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

  private static final Long USER_ID = 42L;
  private static final Long CREDENTIAL_ID = 7L;
  private static final String PROVIDER_USER_ID = "google-sub-1";
  private static final Instant CREATED_AT = Instant.parse("2026-09-01T00:00:00Z");
  private static final Instant NOW = Instant.parse("2026-09-15T00:00:00Z");
  private static final String EMAIL = "member@example.com";
  private static final String NEW_EMAIL = "member.new@example.com";
  private static final String NICKNAME = "조용한고양이";
  private static final Long NICKNAME_CODE = 184_233L;

  @Mock private UserRepository userRepository;
  @Mock private CredentialRepository credentialRepository;
  @Mock private UserEmailRepository userEmailRepository;
  @Mock private UserProfileRepository userProfileRepository;
  @Mock private UserProfileService userProfileService;

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

  private UserService userService;
  private User user;
  private Credential credential;

  @BeforeEach
  void setUp() {
    userService =
        new UserService(
            userRepository,
            credentialRepository,
            userEmailRepository,
            userProfileRepository,
            userProfileService,
            clock);
    user = User.register(UUID.randomUUID(), "김영표", null, CREATED_AT);
    ReflectionTestUtils.setField(user, "id", USER_ID);
    credential = Credential.issue(user, AuthProvider.GOOGLE, PROVIDER_USER_ID);
    ReflectionTestUtils.setField(credential, "id", CREDENTIAL_ID);
  }

  @Nested
  @DisplayName("계정 생성")
  class Register {

    @Test
    @DisplayName("저장된 자격 증명을 가리키는 현재 이메일 행을 자격 증명 뒤에 만든다")
    void issuesEmailRowAfterCredential() {
      given(credentialRepository.findActive(AuthProvider.GOOGLE, PROVIDER_USER_ID))
          .willReturn(Optional.empty());
      given(userRepository.save(any(User.class))).willReturn(user);
      given(credentialRepository.save(any(Credential.class))).willReturn(credential);

      userService.register(
          new RegisterAccountCommand(
              AuthProvider.GOOGLE,
              PROVIDER_USER_ID,
              "김영표",
              EMAIL,
              true,
              null,
              new RegisterAccountCommand.Profile(
                  LocalDate.of(2001, 4, 16), "KR", Gender.OTHER, Language.KO)));

      ArgumentCaptor<UserEmail> saved = ArgumentCaptor.forClass(UserEmail.class);
      InOrder order = inOrder(credentialRepository, userEmailRepository);
      order.verify(credentialRepository).save(any(Credential.class));
      order.verify(userEmailRepository).save(saved.capture());
      assertThat(saved.getValue().getCredential()).isSameAs(credential);
      assertThat(saved.getValue())
          .extracting(
              UserEmail::getEmail,
              UserEmail::isVerified,
              UserEmail::getVerifiedAt,
              UserEmail::getReplacedAt)
          .containsExactly(EMAIL, true, NOW, null);
    }
  }

  @Nested
  @DisplayName("로그인 동기화 — 같은 주소")
  class SameAddress {

    @Test
    @DisplayName("미인증이 인증으로 오르면 같은 행에 인증 시각을 찍는다")
    void upgradesExistingRow() {
      UserEmail current = UserEmail.issue(user, credential, EMAIL, false, CREATED_AT);
      givenCurrent(current);

      userService.syncProfile(sync(EMAIL, true));

      assertThat(current)
          .extracting(UserEmail::isVerified, UserEmail::getVerifiedAt, UserEmail::getUpdatedAt)
          .containsExactly(true, NOW, NOW);
      verify(userEmailRepository, never()).save(any());
    }

    @Test
    @DisplayName("인증된 주소에 미인증 응답(누락 포함)이 오면 유지하고 계정 id만 담아 경고한다")
    void ignoresDowngrade() {
      UserEmail current = UserEmail.issue(user, credential, EMAIL, true, CREATED_AT);
      givenCurrent(current);

      try (CapturedLogs logs = CapturedLogs.of(UserService.class)) {
        userService.syncProfile(sync(EMAIL, false));

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("userId=42")
            .doesNotContain(EMAIL)
            .doesNotContain(PROVIDER_USER_ID);
      }
      assertThat(current)
          .extracting(UserEmail::isVerified, UserEmail::getVerifiedAt)
          .containsExactly(true, CREATED_AT);
      verify(userEmailRepository, never()).save(any());
    }

    @Test
    @DisplayName("미인증 주소에 미인증 응답이 오면 조용히 유지한다")
    void keepsUnverifiedQuietly() {
      UserEmail current = UserEmail.issue(user, credential, EMAIL, false, CREATED_AT);
      givenCurrent(current);

      try (CapturedLogs logs = CapturedLogs.of(UserService.class)) {
        userService.syncProfile(sync(EMAIL, false));

        assertThat(logs.warnings()).isEmpty();
      }
      assertThat(current)
          .extracting(UserEmail::isVerified, UserEmail::getVerifiedAt)
          .containsExactly(false, null);
    }
  }

  @Nested
  @DisplayName("로그인 동기화 — 다른 주소")
  class ChangedAddress {

    @Test
    @DisplayName("현재 행에 교체 시각을 찍어 flush한 뒤 새 주소의 현재 행을 만든다")
    void replacesThenIssues() {
      UserEmail current = UserEmail.issue(user, credential, EMAIL, true, CREATED_AT);
      givenCurrent(current);

      userService.syncProfile(sync(NEW_EMAIL, true));

      assertThat(current.getReplacedAt()).isEqualTo(NOW);
      // 교체 표시가 먼저 DB에 닿아야 새 현재 행이 부분 유니크 인덱스에 걸리지 않는다.
      ArgumentCaptor<UserEmail> saved = ArgumentCaptor.forClass(UserEmail.class);
      InOrder order = inOrder(userEmailRepository);
      order.verify(userEmailRepository).flush();
      order.verify(userEmailRepository).save(saved.capture());
      assertThat(saved.getValue())
          .extracting(
              UserEmail::getEmail,
              UserEmail::isVerified,
              UserEmail::getVerifiedAt,
              UserEmail::getReplacedAt)
          .containsExactly(NEW_EMAIL, true, NOW, null);
    }
  }

  @Nested
  @DisplayName("로그인 동기화 — 현재 행 없음")
  class NoCurrentRow {

    @Test
    @DisplayName("받은 값 그대로 현재 행을 새로 만든다")
    void issuesNewRow() {
      givenCredential();
      given(userEmailRepository.findCurrentByCredentialId(CREDENTIAL_ID))
          .willReturn(Optional.empty());

      userService.syncProfile(sync(EMAIL, false));

      ArgumentCaptor<UserEmail> saved = ArgumentCaptor.forClass(UserEmail.class);
      verify(userEmailRepository).save(saved.capture());
      assertThat(saved.getValue())
          .extracting(UserEmail::getEmail, UserEmail::isVerified, UserEmail::getVerifiedAt)
          .containsExactly(EMAIL, false, null);
      verify(userEmailRepository, never()).flush();
    }
  }

  @Nested
  @DisplayName("내 정보 조회")
  class GetProfile {

    @Test
    @DisplayName("이름·코드는 프로필 행에서, 이메일은 현재 이메일 행에서 읽는다")
    void readsDisplayValuesFromTheirOwnRows() {
      givenActiveProfile();
      given(userEmailRepository.findCurrentByUserId(USER_ID))
          .willReturn(List.of(UserEmail.issue(user, credential, EMAIL, true, CREATED_AT)));

      assertThat(userService.getProfile(new UserProfileQuery(USER_ID)))
          .isEqualTo(new UserProfileResult(NICKNAME, NICKNAME_CODE, EMAIL));
    }

    @Test
    @DisplayName("프로필 행이 없으면 계정 내부 id만 담아 실패한다")
    void failsWithoutProfileRow() {
      givenActiveUser();
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.empty());

      assertThatThrownBy(() -> userService.getProfile(new UserProfileQuery(USER_ID)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("userId=42")
          .hasMessageNotContaining("@");
    }

    @Test
    @DisplayName("현재 행이 없으면 계정 내부 id만 담아 실패한다")
    void failsWithoutCurrentRow() {
      givenActiveProfile();
      given(userEmailRepository.findCurrentByUserId(USER_ID)).willReturn(List.of());

      assertThatThrownBy(() -> userService.getProfile(new UserProfileQuery(USER_ID)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("0개")
          .hasMessageContaining("userId=42")
          .hasMessageNotContaining("@");
    }

    @Test
    @DisplayName("현재 행이 둘 이상이어도 실패한다")
    void failsWithMultipleCurrentRows() {
      givenActiveProfile();
      given(userEmailRepository.findCurrentByUserId(USER_ID))
          .willReturn(
              List.of(
                  UserEmail.issue(user, credential, EMAIL, true, CREATED_AT),
                  UserEmail.issue(user, credential, NEW_EMAIL, true, CREATED_AT)));

      assertThatThrownBy(() -> userService.getProfile(new UserProfileQuery(USER_ID)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("2개")
          .hasMessageNotContaining("@");
    }
  }

  private void givenActiveUser() {
    given(userRepository.findByIdAndDeletedAtIsNull(USER_ID)).willReturn(Optional.of(user));
  }

  /** 활성 계정은 생성 시점에 이름·코드를 가진 프로필 행을 갖는다 — 표시 조회의 전제다. */
  private void givenActiveProfile() {
    givenActiveUser();
    given(userProfileRepository.findByUserId(USER_ID))
        .willReturn(
            Optional.of(
                UserProfile.create(
                    user,
                    new UserProfile.Values(
                        LocalDate.of(2001, 4, 16), "KR", Gender.OTHER, Language.KO),
                    NICKNAME,
                    NICKNAME_CODE,
                    CREATED_AT)));
  }

  private void givenCredential() {
    givenActiveUser();
    given(credentialRepository.findByUserId(USER_ID)).willReturn(Optional.of(credential));
  }

  private void givenCurrent(UserEmail current) {
    givenCredential();
    given(userEmailRepository.findCurrentByCredentialId(CREDENTIAL_ID))
        .willReturn(Optional.of(current));
  }

  private static SyncProfileCommand sync(String email, boolean verified) {
    return new SyncProfileCommand(USER_ID, "김영표", email, verified, null);
  }
}
