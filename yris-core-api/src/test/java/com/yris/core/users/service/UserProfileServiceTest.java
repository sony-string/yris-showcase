package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.core.common.AuthProvider;
import com.yris.core.common.Gender;
import com.yris.core.common.Language;
import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.dto.interdomain.command.UpdateProfileCommand;
import com.yris.core.users.dto.interdomain.query.DisplayNamesByUserIdsQuery;
import com.yris.core.users.dto.interdomain.query.DisplayNamesQuery;
import com.yris.core.users.dto.interdomain.query.ProfileDetailQuery;
import com.yris.core.users.dto.interdomain.result.DisplayNameResult;
import com.yris.core.users.dto.interdomain.result.GuestIdentityResult;
import com.yris.core.users.dto.interdomain.result.MemberDisplayNameResult;
import com.yris.core.users.dto.interdomain.result.ProfileDetailResult;
import com.yris.core.users.dto.interdomain.result.ProfileSaveResult;
import com.yris.core.users.entity.Credential;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserEmail;
import com.yris.core.users.entity.UserProfile;
import com.yris.core.users.exception.NicknameAttemptsExceededException;
import com.yris.core.users.exception.NicknameChangeCooldownException;
import com.yris.core.users.exception.NicknameCheckUnavailableException;
import com.yris.core.users.exception.NicknameRejectedException;
import com.yris.core.users.moderation.NicknameModerator;
import com.yris.core.users.moderation.Verdict;
import com.yris.core.users.nickname.NicknameGenerator;
import com.yris.core.users.repository.CredentialRepository;
import com.yris.core.users.repository.NicknameAiReviewRepository;
import com.yris.core.users.repository.UserEmailRepository;
import com.yris.core.users.repository.UserProfileRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 프로필의 판정 셋 — 계정 정보 조립, 닉네임 판정 호출 조건, 닉네임 코드 (재)발급 조건, 닉네임 변경 12시간 제한이 요점이다.
 *
 * <p>엔티티를 mock하지 않고 진짜로 만들어 상태를 확인한다: 일괄 교체는 "무엇을 저장했는가"가 아니라 <b>무엇이 비워졌는가</b>가 계약이라 저장 호출을 세는 것으로는
 * 검증되지 않는다. DB를 만지는 repository와 외부 HTTP를 부르는 AI 판정만 mock한다. 트랜잭션 관리자도 mock이다 — 경계를 여닫는 호출만 받고 아무것도
 * 하지 않는다.
 *
 * <p>저장소는 읽기 조회와 잠금 조회에 <b>같은 엔티티</b>를 돌려준다. 그래서 저장을 이어 부르면 앞 저장이 바꾼 상태(변경 횟수·시각)를 뒤 저장이 본다 — 커밋된
 * 행을 다시 읽는 것과 같다.
 */
@ExtendWith(MockitoExtension.class)
class UserProfileServiceTest {

  private static final Long USER_ID = 42L;

  /** 프로필 행 번호 — 점수 행의 키다. 계정 번호({@link #USER_ID})와 다르게 둬야 둘을 헷갈린 코드가 드러난다. */
  private static final long PROFILE_ID = 7L;

  private static final Instant NOW = Instant.parse("2026-07-25T00:00:00Z");
  private static final Instant CREATED_AT = NOW.minus(Duration.ofDays(30));
  private static final LocalDate BIRTH_DATE = LocalDate.of(2001, 4, 16);
  private static final String OAUTH_IMAGE = "https://cdn.yris.live/oauth.png";
  private static final String OAUTH_NAME = "김영표";
  private static final String EMAIL = "member@example.com";
  private static final String ISSUED_NICKNAME = "조용한고양이";

  /** 저장돼 있던 코드 — 재발급 여부는 이 값이 바뀌었는지로 본다. */
  private static final Long STORED_CODE = 123_456L;

  /** AI 판정 통과 — 따로 보는 케이스 밖의 기본 답이다. */
  private static final NicknameAiJudge.Assessment AI_PASSED = aiVerdict(0.1, 0.1);

  /** 닉네임 판정 스위치가 켜진 설정 — 켜짐이면 키도 있다. 따로 보는 케이스 밖의 기본이다. */
  private static final NicknameAiProperties SWITCH_ON =
      new NicknameAiProperties(true, "sk-test", null, null, null);

  /** 3단계가 읽은 한도. */
  private static final NicknameAttemptLimitSettings.Limit LIMIT =
      new NicknameAttemptLimitSettings.Limit(5, 30);

  /** AI 판정 기준값 — 판정기 설정의 기본값과 같다. */
  private static final double AI_THRESHOLD = 0.7;

  @Mock private UserProfileRepository userProfileRepository;

  @Mock private UserEmailRepository userEmailRepository;

  @Mock private CredentialRepository credentialRepository;

  @Mock private NicknameAiReviewRepository nicknameAiReviewRepository;

  @Mock private NicknameModerator nicknameModerator;

  @Mock private NicknameAiJudge nicknameAiJudge;

  @Mock private NicknameAttemptLimit nicknameAttemptLimit;

  @Mock private NicknameGenerator nicknameGenerator;

  @Mock private PlatformTransactionManager transactionManager;

  private final MutableClock clock = new MutableClock(NOW);

  private UserProfileService userProfileService;

  @BeforeEach
  void setUp() {
    userProfileService = service(SWITCH_ON);
    // AI 판정은 따로 보는 케이스 밖에서는 통과다.
    lenient().when(nicknameAiJudge.judge(any(), any(), anyLong())).thenReturn(AI_PASSED);
    // 거절 시도 한도는 따로 보는 케이스 밖에서는 통과다 — 그 판정이 읽은 한도를 돌려준다.
    lenient().when(nicknameAttemptLimit.check(anyLong())).thenReturn(LIMIT);
  }

  private UserProfileService service(NicknameAiProperties aiProperties) {
    return new UserProfileService(
        userProfileRepository,
        userEmailRepository,
        credentialRepository,
        nicknameAiReviewRepository,
        nicknameModerator,
        nicknameAiJudge,
        nicknameAttemptLimit,
        aiProperties,
        nicknameGenerator,
        transactionManager,
        clock);
  }

  /** 닉네임 판정 스위치를 끈 서비스로 바꾼다 — 12시간 제한·거절 시도 한도·AI 판정이 모두 꺼진다(LD-11). */
  private void switchOff() {
    userProfileService = service(NicknameAiProperties.disabled());
  }

  @Nested
  @DisplayName("다른 서비스용 표시 이름 조회")
  class DisplayNames {

    @Test
    @DisplayName("저장소가 고른 프로필마다 부모의 대외 식별자와 닉네임·저장 코드를 옮긴다")
    void mapsEachProfileToIdentifierAndDisplayName() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      UUID uid = profile.getUser().getUid();
      given(userProfileRepository.findActiveByUids(Set.of(uid))).willReturn(List.of(profile));

      List<DisplayNameResult> results =
          userProfileService.findDisplayNames(new DisplayNamesQuery(Set.of(uid)));

      assertThat(results).containsExactly(new DisplayNameResult(uid, "meowing", STORED_CODE));
    }

    @Test
    @DisplayName("내부 번호로 물으면 번호와 닉네임, 6자리로 0 채운 코드를 옮긴다")
    void mapsEachProfileToInternalIdAndPaddedCode() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", 123L);
      given(userProfileRepository.findActiveByUserIds(Set.of(USER_ID)))
          .willReturn(List.of(profile));

      List<MemberDisplayNameResult> results =
          userProfileService.findDisplayNamesByUserIds(
              new DisplayNamesByUserIdsQuery(Set.of(USER_ID)));

      assertThat(results)
          .containsExactly(new MemberDisplayNameResult(USER_ID, "meowing", "000123"));
    }

    @Test
    @DisplayName("내부 번호가 하나도 없으면 저장소를 부르지 않고 빈 결과다")
    void skipsRepositoryForEmptyUserIds() {
      assertThat(
              userProfileService.findDisplayNamesByUserIds(
                  new DisplayNamesByUserIdsQuery(Set.of())))
          .isEmpty();
      verifyNoInteractions(userProfileRepository);
    }
  }

  @Nested
  @DisplayName("비회원 신원 발급")
  class GuestIdentity {

    @Test
    @DisplayName("가입과 같은 발급기로 이름을 짓고 UUID v7 번호와 0을 채운 6자리 코드를 붙인다")
    void issuesNameWithV7NumberAndPaddedCode() {
      given(nicknameGenerator.issue(Language.KO)).willReturn("졸린고양이");

      GuestIdentityResult guest =
          userProfileService.issueGuestIdentity(new IssueGuestIdentityCommand(Language.KO));

      assertThat(guest.nickname()).isEqualTo("졸린고양이");
      assertThat(guest.uid().version()).isEqualTo(7);
      assertThat(guest.nicknameCode()).matches("\\d{6}");
    }

    @Test
    @DisplayName("어디에도 저장하지 않는다")
    void persistsNothing() {
      given(nicknameGenerator.issue(Language.EN)).willReturn("sleepy-cat");

      userProfileService.issueGuestIdentity(new IssueGuestIdentityCommand(Language.EN));

      verifyNoInteractions(
          userProfileRepository,
          userEmailRepository,
          credentialRepository,
          nicknameAiReviewRepository,
          transactionManager);
    }
  }

  @Nested
  @DisplayName("일괄 조회")
  class Query {

    @Test
    @DisplayName("계정 정보를 부모 계정·현재 이메일 행·자격 증명에서 읽어 프로필과 함께 준다")
    void assemblesAccountFromThreeSources() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenAccountRows(profile.getUser());

      ProfileDetailResult result = userProfileService.getProfile(new ProfileDetailQuery(USER_ID));

      assertThat(result.account())
          .isEqualTo(new ProfileDetailResult.Account(OAUTH_NAME, EMAIL, AuthProvider.GOOGLE));
      assertThat(result.birthDate()).isEqualTo(BIRTH_DATE);
      assertThat(result.nickname()).isEqualTo("meowing");
      // 저장된 숫자 그대로다 — 0 채움은 응답을 만드는 자리의 몫이다.
      assertThat(result.nicknameCode()).isEqualTo(STORED_CODE);
      assertThat(result.gender()).isEqualTo(Gender.MALE);
      assertThat(result.countryCode()).isEqualTo("KR");
    }

    @Test
    @DisplayName("현재 이메일 행이 없으면 아무것도 채우지 않고 터진다")
    void failsWithoutCurrentEmail() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      given(userEmailRepository.findCurrentByUserId(USER_ID)).willReturn(List.of());

      assertThatThrownBy(() -> userProfileService.getProfile(new ProfileDetailQuery(USER_ID)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("0개")
          .hasMessageNotContaining(EMAIL);
    }

    @Test
    @DisplayName("현재 이메일 행이 둘이면 아무 행이나 고르지 않고 터진다")
    void failsWithTwoCurrentEmails() {
      // 아무 행이나 골라 응답하면 깨진 불변식이 조용히 묻힌다 — 메시지에는 계정 id와 행 수만 싣는다.
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      given(userEmailRepository.findCurrentByUserId(USER_ID))
          .willReturn(List.of(emailOf(profile.getUser()), emailOf(profile.getUser())));

      assertThatThrownBy(() -> userProfileService.getProfile(new ProfileDetailQuery(USER_ID)))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("2개")
          .hasMessageNotContaining(EMAIL);
    }

    @Test
    @DisplayName("자격 증명이 없으면 터진다")
    void failsWithoutCredential() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      given(userEmailRepository.findCurrentByUserId(USER_ID))
          .willReturn(List.of(emailOf(profile.getUser())));
      given(credentialRepository.findByUserId(USER_ID)).willReturn(Optional.empty());

      assertThatThrownBy(() -> userProfileService.getProfile(new ProfileDetailQuery(USER_ID)))
          .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("탈퇴한 계정의 프로필은 조회되지 않는다")
    void rejectsWithdrawnAccount() {
      User withdrawn = activeUser();
      withdrawn.withdraw(NOW);
      givenProfile(
          UserProfile.create(
              withdrawn, values(null, null), ISSUED_NICKNAME, STORED_CODE, CREATED_AT));

      assertThatThrownBy(() -> userProfileService.getProfile(new ProfileDetailQuery(USER_ID)))
          .isInstanceOf(UnauthenticatedException.class);
    }

    @Test
    @DisplayName("프로필 행이 없으면 401로 끊는다")
    void rejectsMissingProfile() {
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.empty());

      assertThatThrownBy(() -> userProfileService.getProfile(new ProfileDetailQuery(USER_ID)))
          .isInstanceOf(UnauthenticatedException.class);
    }
  }

  @Nested
  @DisplayName("일괄 수정")
  class Replace {

    @Test
    @DisplayName("세 항목을 통째로 교체하고 생년월일은 건드리지 않는다")
    void replacesThreeItemsAndKeepsBirthDate() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "meowing", Gender.FEMALE, "ZZ"));

      assertThat(profile.getCountryCode()).isEqualTo("ZZ");
      assertThat(profile.getGender()).isEqualTo(Gender.FEMALE);
      assertThat(profile.getUpdatedAt()).isEqualTo(NOW);
      // 생년월일은 이 계약에 없다 — 손대지 않는다.
      assertThat(profile.getBirthDate()).isEqualTo(BIRTH_DATE);
      verify(userProfileRepository, never()).existsByNicknameAndNicknameCode(any(), any());
      // 닉네임이 그대로라 판정을 부르지 않는다(LD-3).
      verify(nicknameModerator, never()).check(any());
    }

    @Test
    @DisplayName("저장된 엔티티 값으로 결과를 돌려준다")
    void returnsSavedValues() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);

      ProfileSaveResult result =
          userProfileService.replaceProfile(
              new UpdateProfileCommand(USER_ID, "meowing", Gender.FEMALE, "ZZ"));

      // 코드는 숫자 그대로 싣는다 — 문자열 변환은 응답을 만드는 자리의 몫이다.
      assertThat(result)
          .isEqualTo(
              new ProfileSaveResult(BIRTH_DATE, "meowing", STORED_CODE, Gender.FEMALE, "ZZ"));
    }

    @Test
    @DisplayName("닉네임이 그대로면 코드를 재발급하지 않는다")
    void keepsCodeWhenNicknameIsUnchanged() {
      // 같은 본문으로 두 번 보내면 결과가 같아야 한다(멱등).
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "meowing", Gender.MALE, "KR"));

      assertThat(profile.getNicknameCode()).isEqualTo(STORED_CODE);
      verify(userProfileRepository, never()).existsByNicknameAndNicknameCode(any(), any());
      verify(nicknameModerator, never()).check(any());
    }

    @Test
    @DisplayName("국가만 바뀌면 코드를 그대로 둔다")
    void keepsCodeWhenOnlyCountryChanges() {
      // 코드에 국가가 없으므로 맞출 것이 없다 — 남에게 알려 준 식별 코드가 조용히 달라지지 않는다.
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "meowing", Gender.MALE, "JP"));

      assertThat(profile.getCountryCode()).isEqualTo("JP");
      assertThat(profile.getNicknameCode()).isEqualTo(STORED_CODE);
      verify(nicknameModerator, never()).check(any());
    }

    @Test
    @DisplayName("닉네임이 바뀌면 코드를 재발급한다")
    void reissuesCodeWhenNicknameChanges() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "nyang", Gender.MALE, "KR"));

      // 새 난수가 옛 값과 우연히 같을 수 있으므로, 재발급의 증거는 값이 아니라 충돌 조회 호출이다.
      verify(userProfileRepository).existsByNicknameAndNicknameCode(eq("nyang"), any());
      assertThat(profile.getNicknameCode()).isBetween(0L, 999_999L);
    }

    @Test
    @DisplayName("(닉네임, 코드)가 이미 있으면 새 난수로 다시 뽑는다")
    void retriesOnNicknameCodeCollision() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any()))
          .willReturn(true, true, true, true, false);

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "nyang", Gender.MALE, "KR"));

      verify(userProfileRepository, times(5)).existsByNicknameAndNicknameCode(any(), any());
      assertThat(profile.getNicknameCode()).isBetween(0L, 999_999L);
    }

    @Test
    @DisplayName("재시도 상한을 넘기면 저장하지 않고 터진다")
    void failsAfterCodeRetryLimit() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(true);

      assertThatThrownBy(
              () ->
                  userProfileService.replaceProfile(
                      new UpdateProfileCommand(USER_ID, "nyang", Gender.MALE, "KR")))
          .isInstanceOf(IllegalStateException.class);

      assertThat(profile.getNickname()).isEqualTo("meowing");
    }
  }

  @Nested
  @DisplayName("닉네임 판정 훅")
  class Moderation {

    private static final String REJECTED_NICKNAME = "바보짱";

    @Test
    @DisplayName("차단이면 422로 끊고 프로필을 건드리지 않는다")
    void rejectsForbiddenNickname() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      given(nicknameModerator.check(REJECTED_NICKNAME))
          .willReturn(Verdict.rejected("바보", REJECTED_NICKNAME));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command(REJECTED_NICKNAME)))
          .isInstanceOf(NicknameRejectedException.class);

      // 저장이 일어나지 않았다는 증거 — 일괄 교체는 updatedAt을 반드시 갱신한다.
      verify(nicknameModerator, times(1)).check(REJECTED_NICKNAME);
      assertThat(profile.getNickname()).isEqualTo("meowing");
      assertThat(profile.getNicknameCode()).isEqualTo(STORED_CODE);
      assertThat(profile.getUpdatedAt()).isEqualTo(CREATED_AT);
    }

    @Test
    @DisplayName("차단 로그 한 줄에 사용자 ID·원문·걸린 낱말·걸린 후보를 남긴다")
    void logsRejection() {
      // 걸린 낱말은 응답이 아니라 여기에만 남는다 — 오탐 신고를 받았을 때 허용 낱말을 정하는 유일한 근거다.
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      given(nicknameModerator.check(REJECTED_NICKNAME)).willReturn(Verdict.rejected("바보", "바보짱"));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(REJECTED_NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos())
            .singleElement()
            .asString()
            .contains(String.valueOf(USER_ID), REJECTED_NICKNAME, "바보", "바보짱");
      }
    }

    @Test
    @DisplayName("자판 읽기로 걸린 차단은 로그에 그 표시가 남는다 — 원문 후보에서 걸린 차단은 false다")
    void logsKeyboardReadingRejection() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      given(nicknameModerator.check("Tlqkfsus"))
          .willReturn(Verdict.rejectedByKeyboardReading("씨발", "씨발년"));
      given(nicknameModerator.check(REJECTED_NICKNAME))
          .willReturn(Verdict.rejected("바보", REJECTED_NICKNAME));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command("Tlqkfsus")))
            .isInstanceOf(NicknameRejectedException.class);
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(REJECTED_NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos()).hasSize(2);
        assertThat(logs.infos().get(0))
            .contains("Tlqkfsus", "씨발", "씨발년", "viaKeyboardReading=true");
        assertThat(logs.infos().get(1)).contains("viaKeyboardReading=false");
      }
    }

    @Test
    @DisplayName("예약어에 걸린 차단은 로그에 걸린 목록이 RESERVED로 남는다 — 금칙어는 FORBIDDEN")
    void logsMatchedList() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      given(nicknameModerator.check("운영자짱"))
          .willReturn(Verdict.rejected(Verdict.MatchedList.RESERVED, "운영자", "운영자짱", false));
      given(nicknameModerator.check(REJECTED_NICKNAME))
          .willReturn(Verdict.rejected("바보", REJECTED_NICKNAME));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command("운영자짱")))
            .isInstanceOf(NicknameRejectedException.class);
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(REJECTED_NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos().get(0)).contains("matchedList=RESERVED", "운영자");
        assertThat(logs.infos().get(1)).contains("matchedList=FORBIDDEN", "바보");
      }
    }

    @Test
    @DisplayName("통과면 판정을 한 번만 부르고 저장을 이어 간다")
    void savesWhenModerationPasses() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);

      userProfileService.replaceProfile(command("아리스"));

      verify(nicknameModerator, times(1)).check("아리스");
      assertThat(profile.getNickname()).isEqualTo("아리스");
      assertThat(profile.getUpdatedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("닉네임이 바뀌면 판정을 한 번 부른다")
    void callsModerationWhenNicknameChanges() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);

      userProfileService.replaceProfile(command("aris"));

      verify(nicknameModerator, times(1)).check("aris");
    }

    @Test
    @DisplayName("닉네임이 저장값과 같으면 판정을 부르지 않는다")
    void skipsModerationWhenNicknameIsUnchanged() {
      // 저장된 닉네임을 다시 검사하지 않는다 — 목록이 바뀐 뒤 성별만 고쳐도 저장이 막히는 경로를 없앤다(LD-3).
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));

      userProfileService.replaceProfile(command("meowing"));

      verify(nicknameModerator, never()).check(any());
    }

    @Test
    @DisplayName("대소문자만 달라도 다른 닉네임이라 판정을 부르고 코드를 재발급한다")
    void treatsCaseDifferenceAsChange() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);

      userProfileService.replaceProfile(command("Meowing"));

      verify(nicknameModerator, times(1)).check("Meowing");
      verify(userProfileRepository).existsByNicknameAndNicknameCode(eq("Meowing"), any());
      assertThat(profile.getNickname()).isEqualTo("Meowing");
    }

    @Test
    @DisplayName("가입 경로가 발급한 이름은 판정을 타지 않는다")
    void skipsModerationOnSignupPath() {
      // 낱말 풀을 우리가 고르므로 걸릴 수가 없고, 판정을 두면 우리가 만든 이름에 가입이 막히는 경로가 생긴다.
      givenIssuedNickname();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);

      userProfileService.create(activeUser(), values("KR", null));

      verify(nicknameModerator, never()).check(any());
    }

    private UpdateProfileCommand command(String nickname) {
      return new UpdateProfileCommand(USER_ID, nickname, Gender.MALE, "KR");
    }
  }

  @Nested
  @DisplayName("닉네임 변경 12시간 제한")
  class Cooldown {

    @Test
    @DisplayName("발급 이름에서 처음 바꾸는 변경은 제한을 남기지 않아 두 번째 변경이 곧바로 된다")
    void firstChangeLeavesNoCooldown() {
      UserProfile profile = issuedProfile();
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command("냐옹"));
      clock.advance(Duration.ofMinutes(1));
      userProfileService.replaceProfile(command("야옹"));

      assertThat(profile.getNickname()).isEqualTo("야옹");
      assertThat(profile.getNicknameChangeCount()).isEqualTo(2);
      assertThat(profile.getNicknameChangedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(1)));
    }

    @Test
    @DisplayName("세 번째 변경은 직전 변경 12시간 전이면 429이고 다시 바꿀 수 있는 시각은 직전 변경 + 12시간이다")
    void rejectsThirdChangeWithinTwelveHours() {
      UserProfile profile = profileChangedTwice();
      Instant lastChangedAt = profile.getNicknameChangedAt();
      givenProfile(profile);
      clock.advance(Duration.ofHours(12).minusSeconds(1));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("나비")))
          .isInstanceOfSatisfying(
              NicknameChangeCooldownException.class,
              e ->
                  assertThat(e.nextChangeAt()).isEqualTo(lastChangedAt.plus(Duration.ofHours(12))));
      // 거절된 시도는 세지 않는다 — 횟수도 시각도 그대로다.
      assertThat(profile.getNickname()).isEqualTo("야옹");
      assertThat(profile.getNicknameChangeCount()).isEqualTo(2);
      assertThat(profile.getNicknameChangedAt()).isEqualTo(lastChangedAt);
    }

    @Test
    @DisplayName("직전 변경 뒤 정확히 12시간이 지난 순간은 바꿀 수 있다")
    void allowsChangeExactlyTwelveHoursLater() {
      UserProfile profile = profileChangedTwice();
      Instant lastChangedAt = profile.getNicknameChangedAt();
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();
      clock.set(lastChangedAt.plus(Duration.ofHours(12)));

      userProfileService.replaceProfile(command("나비"));

      assertThat(profile.getNickname()).isEqualTo("나비");
      assertThat(profile.getNicknameChangeCount()).isEqualTo(3);
      assertThat(profile.getNicknameChangedAt())
          .isEqualTo(lastChangedAt.plus(Duration.ofHours(12)));
    }

    @Test
    @DisplayName("같은 닉네임 재저장과 성별·국가만 바꾼 저장은 세지 않고 제한 중에도 된다")
    void sameNicknameSaveIsNotCountedAndNotBlocked() {
      UserProfile profile = profileChangedTwice();
      Instant lastChangedAt = profile.getNicknameChangedAt();
      givenProfile(profile);
      clock.advance(Duration.ofHours(1));

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "야옹", Gender.FEMALE, "JP"));

      assertThat(profile.getGender()).isEqualTo(Gender.FEMALE);
      assertThat(profile.getCountryCode()).isEqualTo("JP");
      assertThat(profile.getNicknameChangeCount()).isEqualTo(2);
      assertThat(profile.getNicknameChangedAt()).isEqualTo(lastChangedAt);
      verify(nicknameModerator, never()).check(any());
      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
    }

    @Test
    @DisplayName("금칙어·AI 판정에 걸려 거절된 시도는 세지 않는다")
    void rejectedAttemptsAreNotCounted() {
      UserProfile profile = issuedProfile();
      givenProfile(profile);
      given(nicknameModerator.check("바보짱")).willReturn(Verdict.rejected("바보", "바보짱"));
      given(nicknameModerator.check("나쁜이름")).willReturn(Verdict.passed());
      given(nicknameAiJudge.judge(eq("나쁜이름"), any(), anyLong())).willReturn(aiVerdict(0.9, 0.01));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("바보짱")))
          .isInstanceOf(NicknameRejectedException.class);
      assertThatThrownBy(() -> userProfileService.replaceProfile(command("나쁜이름")))
          .isInstanceOf(NicknameRejectedException.class);

      assertThat(profile.getNicknameChangeCount()).isZero();
      assertThat(profile.getNicknameChangedAt()).isNull();
    }

    @Test
    @DisplayName("변경 시각은 초 단위로 내려 저장한다 — 응답의 nextChangeAt과 판정 기준이 같은 수다")
    void truncatesChangedAtToSeconds() {
      UserProfile profile = issuedProfile();
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();
      clock.set(NOW.plusMillis(999));

      userProfileService.replaceProfile(command("냐옹"));

      assertThat(profile.getNicknameChangedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("제한에 걸리면 금칙어·AI 판정을 부르지 않는다")
    void skipsModerationWhenBlocked() {
      givenProfile(profileChangedTwice());

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("나비")))
          .isInstanceOf(NicknameChangeCooldownException.class);

      verify(nicknameModerator, never()).check(any());
      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
    }

    @Test
    @DisplayName("판정 뒤 잠근 행이 그 사이 제한에 걸렸으면 429이고 잠근 행을 바꾸지 않는다")
    void recheckUnderLockRejectsConcurrentChange() {
      // 읽을 때는 변경 1회라 제한 밖이었다. 판정을 기다리는 사이 같은 사용자의 다른 저장이 커밋돼 잠근 행은 2회·방금 변경이다.
      UserProfile snapshot = issuedProfile();
      snapshot.replace(replacement("냐옹"), STORED_CODE, NOW.minus(Duration.ofHours(1)));
      UserProfile locked = issuedProfile();
      locked.replace(replacement("냐옹"), STORED_CODE, NOW.minus(Duration.ofHours(1)));
      locked.replace(replacement("야옹"), STORED_CODE, NOW);
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(snapshot));
      given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(locked));
      givenModerationPasses();

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("나비")))
          .isInstanceOfSatisfying(
              NicknameChangeCooldownException.class,
              e -> assertThat(e.nextChangeAt()).isEqualTo(NOW.plus(Duration.ofHours(12))));

      verify(nicknameAiJudge).judge(eq("나비"), any(), anyLong());
      assertThat(locked.getNickname()).isEqualTo("야옹");
      assertThat(locked.getNicknameChangeCount()).isEqualTo(2);
    }

    /** 발급 이름 그대로인 프로필 — 변경 0회. */
    private UserProfile issuedProfile() {
      return profileOf(values("KR", Gender.MALE), ISSUED_NICKNAME, STORED_CODE);
    }

    /** 발급 이름에서 두 번 바꾼 프로필 — 마지막 변경이 지금(NOW)이다. 다음 변경부터 제한을 받는다. */
    private UserProfile profileChangedTwice() {
      UserProfile profile = issuedProfile();
      profile.replace(replacement("냐옹"), STORED_CODE, NOW.minus(Duration.ofDays(1)));
      profile.replace(replacement("야옹"), STORED_CODE, NOW);
      return profile;
    }

    private UserProfile.Replacement replacement(String nickname) {
      return new UserProfile.Replacement(nickname, Gender.MALE, "KR");
    }

    private UpdateProfileCommand command(String nickname) {
      return new UpdateProfileCommand(USER_ID, nickname, Gender.MALE, "KR");
    }
  }

  @Nested
  @DisplayName("거절 시도 한도와 닉네임 판정 스위치")
  class AttemptLimitAndSwitch {

    @Test
    @DisplayName("한도는 12시간 제한·목록·AI보다 먼저다 — 한도에 걸리면 뒤를 부르지 않고 세지도 않는다")
    void limitComesFirst() {
      givenProfile(changedTwice());
      given(nicknameAttemptLimit.check(USER_ID))
          .willThrow(new NicknameAttemptsExceededException(NOW.plusSeconds(60)));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("바보짱")))
          .isInstanceOf(NicknameAttemptsExceededException.class);

      verify(nicknameModerator, never()).check(any());
      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
      verify(nicknameAttemptLimit, never()).countRejection(anyLong(), any());
    }

    @Test
    @DisplayName("거절 횟수를 읽지 못하면 그 503이 나가고 뒤를 부르지 않는다")
    void limitReadFailureBlocks() {
      givenProfile(issued());
      given(nicknameAttemptLimit.check(USER_ID)).willThrow(new NicknameCheckUnavailableException());

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("아리스")))
          .isInstanceOf(NicknameCheckUnavailableException.class);

      verify(nicknameModerator, never()).check(any());
      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
    }

    @Test
    @DisplayName("판정 순서는 한도 → 목록 → AI다")
    void checksInOrder() {
      givenProfile(issued());
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command("아리스"));

      InOrder order = inOrder(nicknameAttemptLimit, nicknameModerator, nicknameAiJudge);
      order.verify(nicknameAttemptLimit).check(USER_ID);
      order.verify(nicknameModerator).check("아리스");
      order.verify(nicknameAiJudge).judge(eq("아리스"), any(), eq(USER_ID));
    }

    @Test
    @DisplayName("금칙어 422 뒤에는 그 판정이 읽은 한도로 거절 횟수를 하나 올린다")
    void forbiddenRejectionCounts() {
      givenProfile(issued());
      given(nicknameModerator.check("바보짱")).willReturn(Verdict.rejected("바보", "바보짱"));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("바보짱")))
          .isInstanceOf(NicknameRejectedException.class);

      verify(nicknameAttemptLimit, times(1)).countRejection(USER_ID, LIMIT);
    }

    @Test
    @DisplayName("AI 422 뒤에도 거절 횟수를 하나 올린다")
    void aiRejectionCounts() {
      givenProfile(issued());
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq("아리스"), any(), anyLong())).willReturn(aiVerdict(0.01, 0.9));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("아리스")))
          .isInstanceOf(NicknameRejectedException.class);

      verify(nicknameAttemptLimit, times(1)).countRejection(USER_ID, LIMIT);
    }

    @Test
    @DisplayName("AI 판정 불가(503)·12시간 제한(429)·성공한 저장은 세지 않는다")
    void otherOutcomesAreNotCounted() {
      givenProfile(issued());
      givenModerationPasses();
      givenCodesAreFree();
      given(nicknameAiJudge.judge(eq("먹통"), any(), anyLong()))
          .willThrow(new NicknameCheckUnavailableException());

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("먹통")))
          .isInstanceOf(NicknameCheckUnavailableException.class);
      userProfileService.replaceProfile(command("냐옹"));
      clock.advance(Duration.ofMinutes(1));
      userProfileService.replaceProfile(command("야옹"));
      assertThatThrownBy(() -> userProfileService.replaceProfile(command("나비")))
          .isInstanceOf(NicknameChangeCooldownException.class);

      verify(nicknameAttemptLimit, never()).countRejection(anyLong(), any());
    }

    @Test
    @DisplayName("닉네임이 저장값과 같으면 한도를 읽지 않는다")
    void unchangedNicknameSkipsLimit() {
      givenProfile(changedTwice());

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "야옹", Gender.FEMALE, "JP"));

      verifyNoInteractions(nicknameAttemptLimit);
    }

    @Test
    @DisplayName("스위치가 꺼지면 12시간 제한·한도·AI를 보지 않고 저장한다 — 변경 횟수는 오르고 점수 행은 지운다")
    void switchOffSkipsLimitCooldownAndAi() {
      switchOff();
      UserProfile profile = changedTwice();
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command("나비"));

      assertThat(profile.getNickname()).isEqualTo("나비");
      assertThat(profile.getNicknameChangeCount()).isEqualTo(3);
      assertThat(profile.getNicknameChangedAt()).isEqualTo(NOW);
      verifyNoInteractions(nicknameAttemptLimit, nicknameAiJudge);
      verify(nicknameAiReviewRepository).deleteByUserProfileId(PROFILE_ID);
    }

    @Test
    @DisplayName("스위치가 꺼져도 금칙어는 422다 — 거절 횟수는 올리지 않는다")
    void switchOffStillRejectsForbiddenWords() {
      switchOff();
      givenProfile(changedTwice());
      given(nicknameModerator.check("바보짱")).willReturn(Verdict.rejected("바보", "바보짱"));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("바보짱")))
          .isInstanceOf(NicknameRejectedException.class);

      verifyNoInteractions(nicknameAttemptLimit, nicknameAiJudge);
    }

    @Test
    @DisplayName("스위치가 꺼지면 잠근 행에서도 12시간 제한을 다시 보지 않는다")
    void switchOffSkipsRecheckUnderLock() {
      switchOff();
      UserProfile snapshot = issued();
      UserProfile locked = changedTwice();
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(snapshot));
      given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(locked));
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command("나비"));

      assertThat(locked.getNickname()).isEqualTo("나비");
      assertThat(locked.getNicknameChangeCount()).isEqualTo(3);
    }

    /** 발급 이름 그대로인 프로필 — 변경 0회. */
    private UserProfile issued() {
      return profileOf(values("KR", Gender.MALE), ISSUED_NICKNAME, STORED_CODE);
    }

    /** 발급 이름에서 두 번 바꾼 프로필 — 마지막 변경이 지금(NOW)이라 12시간 제한 중이다. */
    private UserProfile changedTwice() {
      UserProfile profile = issued();
      profile.replace(
          new UserProfile.Replacement("냐옹", Gender.MALE, "KR"),
          STORED_CODE,
          NOW.minus(Duration.ofDays(1)));
      profile.replace(new UserProfile.Replacement("야옹", Gender.MALE, "KR"), STORED_CODE, NOW);
      return profile;
    }

    private UpdateProfileCommand command(String nickname) {
      return new UpdateProfileCommand(USER_ID, nickname, Gender.MALE, "KR");
    }
  }

  @Nested
  @DisplayName("닉네임 AI 판정 훅")
  class AiModeration {

    private static final String NICKNAME = "아리스";

    @Test
    @DisplayName("AI가 차단하면 금칙어 차단과 같은 예외로 끊고 프로필을 건드리지 않는다")
    void rejectsWhenAiBlocks() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(aiVerdict(0.93, 0.01));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
          .isInstanceOf(NicknameRejectedException.class);

      assertThat(profile.getNickname()).isEqualTo("meowing");
      assertThat(profile.getUpdatedAt()).isEqualTo(CREATED_AT);
      verify(userProfileRepository, never()).findByUserIdForUpdate(any());
    }

    @Test
    @DisplayName("차단 로그 한 줄에 사용자 ID·원문·확률을 남긴다")
    void logsProbabilityOnRejection() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(aiVerdict(0.93, 0.01));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos())
            .singleElement()
            .asString()
            .contains(String.valueOf(USER_ID), NICKNAME, "probability=0.93");
      }
    }

    @Test
    @DisplayName("정치 질문이 막으면 차단 로그에 막은 질문이 정치로 남는다")
    void logsPoliticalRejection() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(aiVerdict(0.02, 0.95));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos())
            .singleElement()
            .asString()
            .contains("political_nickname:probability=0.95", "rejectedBy=political_nickname");
      }
    }

    @Test
    @DisplayName("사칭 질문이 막으면 차단 로그에 막은 질문이 사칭으로 남는다")
    void logsImpersonationRejection() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(aiVerdict(0.01, 0.0, 0.98));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos())
            .singleElement()
            .asString()
            .contains(
                "impersonation_nickname:probability=0.98", "rejectedBy=impersonation_nickname");
      }
    }

    @Test
    @DisplayName("모델이 답을 거부해도 차단이고 로그에 refusal로 남는다")
    void rejectsOnRefusal() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(
              aiAssessment(
                  List.of(
                      new NicknameAiJudge.QuestionVerdict(
                          NicknameAiJudge.INAPPROPRIATE_QUESTION, 0.1, false, false),
                      new NicknameAiJudge.QuestionVerdict(
                          NicknameAiJudge.POLITICAL_QUESTION, null, true, true),
                      new NicknameAiJudge.QuestionVerdict(
                          NicknameAiJudge.IMPERSONATION_QUESTION, 0.01, false, false))));

      try (CapturedLogs logs = CapturedLogs.of(UserProfileService.class)) {
        assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
            .isInstanceOf(NicknameRejectedException.class);

        assertThat(logs.infos()).singleElement().asString().contains("refusal");
      }
    }

    @Test
    @DisplayName("판정기에는 부모 계정의 대외 식별자(uid)를 넘긴다 — 내부 ID가 아니다")
    void handsUidToJudge() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command(NICKNAME));

      verify(nicknameAiJudge).judge(NICKNAME, profile.getUser().getUid(), USER_ID);
    }

    @Test
    @DisplayName("판정을 받지 못하면 그 예외가 나가고 저장하지 않는다")
    void doesNotSaveWhenAiIsUnavailable() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willThrow(new NicknameCheckUnavailableException());

      assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
          .isInstanceOf(NicknameCheckUnavailableException.class);

      assertThat(profile.getNickname()).isEqualTo("meowing");
      assertThat(profile.getNicknameChangeCount()).isZero();
      verify(userProfileRepository, never()).findByUserIdForUpdate(any());
    }

    @Test
    @DisplayName("금칙어에 걸리면 AI를 부르지 않는다")
    void skipsAiWhenForbiddenWordMatches() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      given(nicknameModerator.check("바보짱")).willReturn(Verdict.rejected("바보", "바보짱"));

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("바보짱")))
          .isInstanceOf(NicknameRejectedException.class);

      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
    }

    @Test
    @DisplayName("닉네임이 그대로면 AI를 부르지 않는다")
    void skipsAiWhenNicknameIsUnchanged() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));

      userProfileService.replaceProfile(command("meowing"));

      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
    }

    @Test
    @DisplayName("AI 판정은 두 트랜잭션 사이에서 부른다 — 읽기는 읽기 전용, 쓰기는 잠금 조회다")
    void callsAiOutsideTransactions() {
      // 판정을 기다리는 동안 커넥션을 물고 있지 않는다는 것을 열린 트랜잭션 수로 본다.
      AtomicInteger open = new AtomicInteger();
      AtomicInteger openWhileJudging = new AtomicInteger(-1);
      given(transactionManager.getTransaction(any()))
          .willAnswer(
              invocation -> {
                open.incrementAndGet();
                return new SimpleTransactionStatus();
              });
      willAnswer(invocation -> open.decrementAndGet()).given(transactionManager).commit(any());
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      givenCodesAreFree();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willAnswer(
              invocation -> {
                openWhileJudging.set(open.get());
                return AI_PASSED;
              });

      userProfileService.replaceProfile(command(NICKNAME));

      assertThat(openWhileJudging).hasValue(0);
      ArgumentCaptor<TransactionDefinition> definitions =
          ArgumentCaptor.forClass(TransactionDefinition.class);
      verify(transactionManager, times(2)).getTransaction(definitions.capture());
      assertThat(definitions.getAllValues())
          .extracting(TransactionDefinition::isReadOnly)
          .containsExactly(true, false);
      verify(userProfileRepository).findByUserIdForUpdate(USER_ID);
    }

    private UpdateProfileCommand command(String nickname) {
      return new UpdateProfileCommand(USER_ID, nickname, Gender.MALE, "KR");
    }
  }

  @Nested
  @DisplayName("AI 판정 점수 기록")
  class AiReviewScores {

    private static final String NICKNAME = "아리스";

    private static final BigDecimal THRESHOLD = new BigDecimal("0.700");

    @Test
    @DisplayName("닉네임이 바뀌고 AI가 통과시키면 프로필 행 번호로 새 닉네임·점수·기준값·판정 시각을 덮어쓴다")
    void upsertsScoresWhenAiPasses() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(aiVerdict(0.12, 0.34, 0.05));

      userProfileService.replaceProfile(command(NICKNAME));

      assertThat(profile.getNickname()).isEqualTo(NICKNAME);
      verify(nicknameAiReviewRepository)
          .upsertUnreviewed(
              PROFILE_ID,
              NICKNAME,
              new BigDecimal("0.1200"),
              new BigDecimal("0.3400"),
              new BigDecimal("0.0500"),
              THRESHOLD,
              THRESHOLD,
              THRESHOLD,
              NOW);
      verify(nicknameAiReviewRepository, never()).deleteByUserProfileId(anyLong());
    }

    @Test
    @DisplayName("다시 바꾸면 새 닉네임의 점수로 다시 덮어쓴다 — 쓸 때마다 미확인으로 쓰는 한 경로다")
    void upsertsAgainOnNextChange() {
      givenProfile(profileOf(values("KR", Gender.MALE), ISSUED_NICKNAME, STORED_CODE));
      givenModerationPasses();
      givenCodesAreFree();
      given(nicknameAiJudge.judge(eq("냐옹"), any(), anyLong()))
          .willReturn(aiVerdict(0.12, 0.34, 0.05));
      given(nicknameAiJudge.judge(eq("야옹"), any(), anyLong())).willReturn(aiVerdict(0.2, 0.1, 0.3));

      userProfileService.replaceProfile(command("냐옹"));
      clock.advance(Duration.ofMinutes(1));
      userProfileService.replaceProfile(command("야옹"));

      InOrder order = inOrder(nicknameAiReviewRepository);
      order
          .verify(nicknameAiReviewRepository)
          .upsertUnreviewed(
              PROFILE_ID,
              "냐옹",
              new BigDecimal("0.1200"),
              new BigDecimal("0.3400"),
              new BigDecimal("0.0500"),
              THRESHOLD,
              THRESHOLD,
              THRESHOLD,
              NOW);
      order
          .verify(nicknameAiReviewRepository)
          .upsertUnreviewed(
              PROFILE_ID,
              "야옹",
              new BigDecimal("0.2000"),
              new BigDecimal("0.1000"),
              new BigDecimal("0.3000"),
              THRESHOLD,
              THRESHOLD,
              THRESHOLD,
              NOW.plus(Duration.ofMinutes(1)));
    }

    @Test
    @DisplayName("기준값은 그 판정이 쓴 질문별 기준값 셋을 칸마다 남긴다 — 부적절 0.85에서 0.8로 통과한 판정")
    void recordsPerQuestionThresholdsOfJudgement() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      givenCodesAreFree();
      NicknameAiThresholds.Snapshot thresholds =
          new NicknameAiThresholds.Snapshot(
              new NicknameAiThresholds.Threshold(0.85, NicknameAiThresholds.Source.REDIS),
              new NicknameAiThresholds.Threshold(0.6, NicknameAiThresholds.Source.REDIS),
              new NicknameAiThresholds.Threshold(0.7, NicknameAiThresholds.Source.DEFAULT));
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willReturn(
              aiAssessment(
                  List.of(
                      new NicknameAiJudge.QuestionVerdict(
                          NicknameAiJudge.INAPPROPRIATE_QUESTION, 0.8, false, false),
                      new NicknameAiJudge.QuestionVerdict(
                          NicknameAiJudge.POLITICAL_QUESTION, 0.1, false, false),
                      new NicknameAiJudge.QuestionVerdict(
                          NicknameAiJudge.IMPERSONATION_QUESTION, 0.1, false, false)),
                  thresholds));

      userProfileService.replaceProfile(command(NICKNAME));

      verify(nicknameAiReviewRepository)
          .upsertUnreviewed(
              PROFILE_ID,
              NICKNAME,
              new BigDecimal("0.8000"),
              new BigDecimal("0.1000"),
              new BigDecimal("0.1000"),
              new BigDecimal("0.850"),
              new BigDecimal("0.600"),
              new BigDecimal("0.700"),
              NOW);
    }

    @Test
    @DisplayName("판정 시각은 판정이 돌아온 직후의 시계다 — 행 잠금을 기다린 시간은 들지 않는다")
    void judgedAtIsWhenJudgementReturned() {
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(profile));
      given(userProfileRepository.findByUserIdForUpdate(USER_ID))
          .willAnswer(
              invocation -> {
                // 같은 회원의 다른 저장이 잠금을 쥐고 있어 5초를 기다렸다.
                clock.advance(Duration.ofSeconds(5));
                return Optional.of(profile);
              });
      givenModerationPasses();
      givenCodesAreFree();
      given(nicknameAiJudge.judge(eq(NICKNAME), any(), anyLong()))
          .willAnswer(
              invocation -> {
                clock.advance(Duration.ofSeconds(1));
                return aiVerdict(0.1, 0.1);
              });

      userProfileService.replaceProfile(command(NICKNAME));

      ArgumentCaptor<Instant> judgedAt = ArgumentCaptor.forClass(Instant.class);
      verify(nicknameAiReviewRepository)
          .upsertUnreviewed(
              eq(PROFILE_ID),
              eq(NICKNAME),
              any(),
              any(),
              any(),
              any(),
              any(),
              any(),
              judgedAt.capture());
      assertThat(judgedAt.getValue()).isEqualTo(NOW.plusSeconds(1));
      assertThat(profile.getUpdatedAt()).isEqualTo(NOW.plusSeconds(6));
    }

    @Test
    @DisplayName("점수 행은 판정이 끝난 뒤 쓰기 트랜잭션 안에서, 프로필 행을 잠근 다음에 쓴다")
    void writesScoresInsideWriteTransactionAfterLock() {
      AtomicInteger open = new AtomicInteger();
      AtomicReference<Boolean> lastReadOnly = new AtomicReference<>();
      given(transactionManager.getTransaction(any()))
          .willAnswer(
              invocation -> {
                open.incrementAndGet();
                lastReadOnly.set(invocation.<TransactionDefinition>getArgument(0).isReadOnly());
                return new SimpleTransactionStatus();
              });
      willAnswer(invocation -> open.decrementAndGet()).given(transactionManager).commit(any());
      AtomicInteger openWhileWriting = new AtomicInteger(-1);
      AtomicReference<Boolean> readOnlyWhileWriting = new AtomicReference<>();
      willAnswer(
              invocation -> {
                openWhileWriting.set(open.get());
                readOnlyWhileWriting.set(lastReadOnly.get());
                return null;
              })
          .given(nicknameAiReviewRepository)
          .upsertUnreviewed(anyLong(), any(), any(), any(), any(), any(), any(), any(), any());
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command(NICKNAME));

      assertThat(openWhileWriting).hasValue(1);
      assertThat(readOnlyWhileWriting).hasValue(false);
      InOrder order = inOrder(nicknameAiJudge, userProfileRepository, nicknameAiReviewRepository);
      order.verify(nicknameAiJudge).judge(eq(NICKNAME), any(), anyLong());
      order.verify(userProfileRepository).findByUserIdForUpdate(USER_ID);
      order
          .verify(nicknameAiReviewRepository)
          .upsertUnreviewed(anyLong(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("스위치가 꺼져 AI 판정이 돌지 않았으면 옛 점수가 새 닉네임에 붙지 않게 행을 지운다")
    void deletesScoresWhenAiIsDisabled() {
      switchOff();
      UserProfile profile = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      givenProfile(profile);
      givenModerationPasses();
      givenCodesAreFree();

      userProfileService.replaceProfile(command(NICKNAME));

      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());

      assertThat(profile.getNickname()).isEqualTo(NICKNAME);
      verify(nicknameAiReviewRepository).deleteByUserProfileId(PROFILE_ID);
      verify(nicknameAiReviewRepository, never())
          .upsertUnreviewed(anyLong(), any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("같은 닉네임 재저장과 성별·국가만 바꾼 저장은 점수 행을 건드리지 않는다")
    void leavesScoresWhenNicknameIsUnchanged() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));

      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "meowing", Gender.MALE, "KR"));
      userProfileService.replaceProfile(
          new UpdateProfileCommand(USER_ID, "meowing", Gender.FEMALE, "JP"));

      verifyNoInteractions(nicknameAiReviewRepository);
    }

    @Test
    @DisplayName("금칙어·AI 차단(422)과 판정 불가(503)로 거절된 시도는 점수 행을 건드리지 않는다")
    void leavesScoresWhenJudgementRejects() {
      givenProfile(profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE));
      given(nicknameModerator.check("바보짱")).willReturn(Verdict.rejected("바보", "바보짱"));
      given(nicknameModerator.check("나쁜이름")).willReturn(Verdict.passed());
      given(nicknameModerator.check("먹통")).willReturn(Verdict.passed());
      given(nicknameAiJudge.judge(eq("나쁜이름"), any(), anyLong())).willReturn(aiVerdict(0.9, 0.01));
      given(nicknameAiJudge.judge(eq("먹통"), any(), anyLong()))
          .willThrow(new NicknameCheckUnavailableException());

      assertThatThrownBy(() -> userProfileService.replaceProfile(command("바보짱")))
          .isInstanceOf(NicknameRejectedException.class);
      assertThatThrownBy(() -> userProfileService.replaceProfile(command("나쁜이름")))
          .isInstanceOf(NicknameRejectedException.class);
      assertThatThrownBy(() -> userProfileService.replaceProfile(command("먹통")))
          .isInstanceOf(NicknameCheckUnavailableException.class);

      verifyNoInteractions(nicknameAiReviewRepository);
    }

    @Test
    @DisplayName("12시간 제한(429)에 걸린 시도는 점수 행을 건드리지 않는다 — 판정을 통과한 뒤 잠근 행에서 걸려도 그렇다")
    void leavesScoresWhenCooldownRejects() {
      // 읽을 때는 변경 1회라 제한 밖이라 판정까지 통과한다. 그 사이 다른 저장이 커밋돼 잠근 행은 2회·방금 변경이다.
      UserProfile snapshot = profileOf(values("KR", Gender.MALE), ISSUED_NICKNAME, STORED_CODE);
      snapshot.replace(replacement("냐옹"), STORED_CODE, NOW.minus(Duration.ofHours(1)));
      UserProfile locked = profileOf(values("KR", Gender.MALE), ISSUED_NICKNAME, STORED_CODE);
      locked.replace(replacement("냐옹"), STORED_CODE, NOW.minus(Duration.ofHours(1)));
      locked.replace(replacement("야옹"), STORED_CODE, NOW);
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(snapshot));
      given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(locked));
      givenModerationPasses();

      assertThatThrownBy(() -> userProfileService.replaceProfile(command(NICKNAME)))
          .isInstanceOf(NicknameChangeCooldownException.class);

      verify(nicknameAiJudge).judge(eq(NICKNAME), any(), anyLong());
      verifyNoInteractions(nicknameAiReviewRepository);
    }

    @Test
    @DisplayName("읽을 때는 그대로였다가 잠근 뒤에야 변경이 된 저장은 판정이 돌지 않았으므로 점수 행을 지운다")
    void deletesScoresWhenChangeAppearsOnlyUnderLock() {
      // 읽을 때 저장값이 냐옹이라 같은 닉네임 재저장이다(판정 없음). 그 사이 다른 저장이 야옹으로 바꿔 커밋했으므로
      // 잠근 행 기준으로는 냐옹으로 되돌리는 변경이다 — 남아 있는 점수는 야옹의 것이다.
      UserProfile snapshot = profileOf(values("KR", Gender.MALE), "냐옹", STORED_CODE);
      UserProfile locked = profileOf(values("KR", Gender.MALE), ISSUED_NICKNAME, STORED_CODE);
      locked.replace(replacement("야옹"), STORED_CODE, NOW.minus(Duration.ofHours(1)));
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(snapshot));
      given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(locked));
      givenCodesAreFree();

      userProfileService.replaceProfile(command("냐옹"));

      assertThat(locked.getNickname()).isEqualTo("냐옹");
      verify(nicknameAiJudge, never()).judge(any(), any(), anyLong());
      verify(nicknameAiReviewRepository).deleteByUserProfileId(PROFILE_ID);
    }

    @Test
    @DisplayName("읽을 때는 변경이라 판정을 탔어도 잠근 행이 이미 그 닉네임이면 변경이 아니라 점수 행을 건드리지 않는다")
    void leavesScoresWhenSameNicknameWasSavedFirst() {
      // 같은 닉네임을 먼저 저장한 쪽이 점수 행을 이미 썼다.
      UserProfile snapshot = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      UserProfile locked = profileOf(values("KR", Gender.MALE), "meowing", STORED_CODE);
      locked.replace(replacement(NICKNAME), STORED_CODE, NOW.minus(Duration.ofMinutes(1)));
      given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(snapshot));
      given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(locked));
      givenModerationPasses();

      userProfileService.replaceProfile(command(NICKNAME));

      verify(nicknameAiJudge).judge(eq(NICKNAME), any(), anyLong());
      verifyNoInteractions(nicknameAiReviewRepository);
    }

    private UserProfile.Replacement replacement(String nickname) {
      return new UserProfile.Replacement(nickname, Gender.MALE, "KR");
    }

    private UpdateProfileCommand command(String nickname) {
      return new UpdateProfileCommand(USER_ID, nickname, Gender.MALE, "KR");
    }
  }

  @Nested
  @DisplayName("가입 시 생성")
  class Create {

    @Test
    @DisplayName("발급 언어로 이름을 뽑고 난수 코드를 붙인다")
    void issuesNicknameAndCode() {
      given(nicknameGenerator.issue(Language.KO)).willReturn(ISSUED_NICKNAME);
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);

      userProfileService.create(
          activeUser(), new UserProfile.Values(BIRTH_DATE, "KR", Gender.OTHER, Language.KO));

      UserProfile saved = savedProfile();
      assertThat(saved.getBirthDate()).isEqualTo(BIRTH_DATE);
      assertThat(saved.getNickname()).isEqualTo(ISSUED_NICKNAME);
      assertThat(saved.getNicknameCode()).isBetween(0L, 999_999L);
      assertThat(saved.getGender()).isEqualTo(Gender.OTHER);
      assertThat(saved.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    @DisplayName("코드 발급이 상한을 넘기면 프로필을 저장하지 않는다")
    void failsWithoutSavingWhenCodeCannotBeIssued() {
      // 가입 트랜잭션 안이라 이 예외가 계정까지 통째로 되돌린다.
      givenIssuedNickname();
      given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(true);

      assertThatThrownBy(() -> userProfileService.create(activeUser(), values("KR", Gender.OTHER)))
          .isInstanceOf(IllegalStateException.class);

      verify(userProfileRepository, never()).save(any());
    }

    private UserProfile savedProfile() {
      ArgumentCaptor<UserProfile> captor = ArgumentCaptor.forClass(UserProfile.class);
      verify(userProfileRepository).save(captor.capture());
      return captor.getValue();
    }
  }

  /**
   * 읽기 조회와 잠금 조회가 같은 엔티티를 돌려준다. 잠금 조회는 저장까지 가는 케이스만 부르므로 lenient다 — 조회 케이스와 판정에 걸리는 케이스는 쓰기 트랜잭션까지
   * 가지 않는다.
   */
  /** AI 판정 결과 — 부적절·정치 확률을 기준값 0.7로 판정한 모양이다. 사칭은 낮다. */
  private static NicknameAiJudge.Assessment aiVerdict(double inappropriate, double political) {
    return aiVerdict(inappropriate, political, 0.01);
  }

  /** AI 판정 결과 — 세 질문의 확률을 기준값 0.7로 판정한 모양이다. */
  private static NicknameAiJudge.Assessment aiVerdict(
      double inappropriate, double political, double impersonation) {
    return aiAssessment(
        List.of(
            new NicknameAiJudge.QuestionVerdict(
                NicknameAiJudge.INAPPROPRIATE_QUESTION,
                inappropriate,
                false,
                inappropriate >= AI_THRESHOLD),
            new NicknameAiJudge.QuestionVerdict(
                NicknameAiJudge.POLITICAL_QUESTION, political, false, political >= AI_THRESHOLD),
            new NicknameAiJudge.QuestionVerdict(
                NicknameAiJudge.IMPERSONATION_QUESTION,
                impersonation,
                false,
                impersonation >= AI_THRESHOLD)));
  }

  /** 질문별 판정을 판정기가 돌려주는 모양으로 묶는다 — 하나라도 차단이면 차단, 아니면 통과다. 기준값은 셋 다 설정값 0.7이다. */
  private static NicknameAiJudge.Assessment aiAssessment(
      List<NicknameAiJudge.QuestionVerdict> questions) {
    return aiAssessment(questions, NicknameAiThresholds.Snapshot.ofDefault(AI_THRESHOLD));
  }

  /** 질문별 판정과 그 판정이 쓴 기준값 묶음을 판정기가 돌려주는 모양으로 묶는다. 자판 읽기·지연·토큰은 저장 경로가 보지 않는다. */
  private static NicknameAiJudge.Assessment aiAssessment(
      List<NicknameAiJudge.QuestionVerdict> questions, NicknameAiThresholds.Snapshot thresholds) {
    NicknameAiJudge.Outcome outcome =
        questions.stream().anyMatch(NicknameAiJudge.QuestionVerdict::rejected)
            ? NicknameAiJudge.Outcome.REJECTED
            : NicknameAiJudge.Outcome.PASSED;
    return new NicknameAiJudge.Assessment(
        outcome, null, questions, null, Duration.ofMillis(300), null, thresholds);
  }

  private void givenProfile(UserProfile profile) {
    given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(profile));
    lenient()
        .when(userProfileRepository.findByUserIdForUpdate(USER_ID))
        .thenReturn(Optional.of(profile));
  }

  private void givenCodesAreFree() {
    given(userProfileRepository.existsByNicknameAndNicknameCode(any(), any())).willReturn(false);
  }

  /** 판정 자체는 {@code users.moderation}의 몫이라 여기서는 통과·차단만 준다. */
  private void givenModerationPasses() {
    given(nicknameModerator.check(any())).willReturn(Verdict.passed());
  }

  /** 발급 규칙은 {@code users.nickname}의 몫이라 여기서는 결과 문자열만 준다. */
  private void givenIssuedNickname() {
    given(nicknameGenerator.issue(any())).willReturn(ISSUED_NICKNAME);
  }

  /** id를 채워 둔다 — 점수 행을 프로필 행 번호로 쓰기 때문이다. 영속화 없이 만든 엔티티라 직접 넣는다. */
  private static UserProfile profileOf(
      UserProfile.Values values, String nickname, Long nicknameCode) {
    UserProfile profile =
        UserProfile.create(activeUser(), values, nickname, nicknameCode, CREATED_AT);
    ReflectionTestUtils.setField(profile, "id", PROFILE_ID);
    return profile;
  }

  private static UserProfile.Values values(String countryCode, Gender gender) {
    return new UserProfile.Values(BIRTH_DATE, countryCode, gender, Language.KO);
  }

  /** 계정 정보 원천 — 현재 이메일 행 하나와 자격 증명 하나. 불변식이 지켜진 정상 상태다. */
  private void givenAccountRows(User user) {
    given(userEmailRepository.findCurrentByUserId(USER_ID)).willReturn(List.of(emailOf(user)));
    given(credentialRepository.findByUserId(USER_ID)).willReturn(Optional.of(credentialOf(user)));
  }

  private static Credential credentialOf(User user) {
    return Credential.issue(user, AuthProvider.GOOGLE, "google-sub-1");
  }

  private static UserEmail emailOf(User user) {
    return UserEmail.issue(user, credentialOf(user), EMAIL, true, CREATED_AT);
  }

  /** id를 채워 둔다 — 계정 정보 원천을 계정 id로 찾기 때문이다. 영속화 없이 만든 엔티티라 직접 넣는다. */
  private static User activeUser() {
    User user = User.register(UUID.randomUUID(), OAUTH_NAME, OAUTH_IMAGE, CREATED_AT);
    ReflectionTestUtils.setField(user, "id", USER_ID);
    return user;
  }

  /** 제한 간격을 건너뛰는 시계 — 같은 프로필에 저장을 이어 부르는 케이스가 쓴다. */
  private static final class MutableClock extends Clock {

    private Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    void set(Instant instant) {
      now = instant;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
