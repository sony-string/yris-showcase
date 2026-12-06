package com.yris.core.users.service;

import com.yris.core.common.UserKind;
import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.common.security.ActiveUserGuard;
import com.yris.core.users.dto.interdomain.command.RegisterAccountCommand;
import com.yris.core.users.dto.interdomain.command.SyncProfileCommand;
import com.yris.core.users.dto.interdomain.command.WithdrawAccountCommand;
import com.yris.core.users.dto.interdomain.query.CredentialAccountQuery;
import com.yris.core.users.dto.interdomain.query.CurrentEmailQuery;
import com.yris.core.users.dto.interdomain.query.SystemAccountQuery;
import com.yris.core.users.dto.interdomain.query.UserProfileQuery;
import com.yris.core.users.dto.interdomain.result.AccountResult;
import com.yris.core.users.dto.interdomain.result.ActiveAccountKindResult;
import com.yris.core.users.dto.interdomain.result.CurrentEmailResult;
import com.yris.core.users.dto.interdomain.result.SystemAccountResult;
import com.yris.core.users.dto.interdomain.result.SystemAccountResult.Verdict;
import com.yris.core.users.dto.interdomain.result.UserProfileResult;
import com.yris.core.users.entity.Credential;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserEmail;
import com.yris.core.users.entity.UserProfile;
import com.yris.core.users.exception.AlreadyRegisteredException;
import com.yris.core.users.repository.CredentialRepository;
import com.yris.core.users.repository.UserEmailRepository;
import com.yris.core.users.repository.UserKindStateRow;
import com.yris.core.users.repository.UserProfileRepository;
import com.yris.core.users.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정 수명주기 — 식별·생성·프로필 3종 갱신·탈퇴 (ARCH §3 users 도메인).
 *
 * <p>{@link ActiveUserGuard} 구현체이기도 하다: 인증 사용자 조회 공통 경로의 활성 검사를 이 도메인이 제공한다(§6 D-1).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserService implements ActiveUserGuard {

  /** {@code uid} 재발급 상한 — UUID v7 충돌은 정상 확률에서 발생하지 않는 방어 경로다(§6 D-10). */
  private static final int MAX_UID_ATTEMPTS = 5;

  private final UserRepository userRepository;
  private final CredentialRepository credentialRepository;
  private final UserEmailRepository userEmailRepository;
  private final UserProfileRepository userProfileRepository;
  private final UserProfileService userProfileService;
  private final Clock clock;

  @Override
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public Optional<Long> resolveActiveId(UUID uid) {
    return uid == null ? Optional.empty() : userRepository.findActiveIdByUid(uid);
  }

  /**
   * 세션 갱신의 활성 검사 — 내부 id와 계정 종류를 함께 준다(ARCH-FDH-336 LD-7).
   *
   * <p>{@link #resolveActiveId}와 활성 조건이 같다. 매 요청 인증 경계({@link ActiveUserGuard})는 종류를 몰라도 되어 그쪽을 바꾸지
   * 않는다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public Optional<ActiveAccountKindResult> resolveActiveAccountKind(UUID uid) {
    return uid == null
        ? Optional.empty()
        : userRepository
            .findActiveKindByUid(uid)
            .map(row -> new ActiveAccountKindResult(row.id(), row.kind()));
  }

  /**
   * 시스템 계정 첫 RT 발급 전의 판정 (SPEC-FDH-336-core-be §3.3 · SD-3·SD-15).
   *
   * <p>발급 판정은 활성 시스템 계정이 있는지 하나다. 아니면 거절 로그의 사유를 정하려고 지운 행까지 한 번 더 읽는다 — 행 없음 → 회원(지움 여부 무관) → 지운
   * 시스템 계정 순서다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public SystemAccountResult resolveSystemAccount(SystemAccountQuery query) {
    if (userRepository.existsActiveSystemByUid(query.uid())) {
      return new SystemAccountResult(Verdict.ACTIVE);
    }
    Verdict verdict =
        userRepository
            .findKindStateByUid(query.uid())
            .map(UserService::rejectionOf)
            .orElse(Verdict.NOT_FOUND);
    return new SystemAccountResult(verdict);
  }

  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public Optional<AccountResult> findActiveAccount(CredentialAccountQuery query) {
    return credentialRepository
        .findActive(query.provider(), query.providerUserId())
        .map(
            credential ->
                new AccountResult(credential.getUser().getId(), credential.getUser().getUid()));
  }

  /**
   * 표시 3종 조회 — 닉네임·식별 코드는 프로필 행에서, 이메일은 계정의 현재 이메일 행에서 읽는다.
   *
   * <p>OAuth 이름·사진이 빠진 것은 화면이 그 값을 더는 그리지 않기 때문이다 — 안 쓰는 개인정보를 계약에 남겨 두면 다음 화면이 그것을 다시 집는다.
   *
   * <p>활성 계정인데 프로필 행이 없거나 현재 이메일 행이 없거나 둘 이상이면 500으로 드러낸다. 가입이 셋을 같은 트랜잭션에서 만들고 계정당 자격 증명이 하나라 정상
   * 경로에서는 생기지 않는 상태이고, 아무 행이나 골라 응답하면 깨진 불변식이 조용히 묻힌다. 예외 메시지가 그대로 오류 로그가 되므로 계정 내부 id와 행 수만 싣는다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public UserProfileResult getProfile(UserProfileQuery query) {
    User user =
        userRepository
            .findByIdAndDeletedAtIsNull(query.userId())
            .orElseThrow(() -> new UnauthenticatedException("활성 계정이 아닙니다."));
    UserProfile profile =
        userProfileRepository
            .findByUserId(user.getId())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "활성 계정에 프로필 행이 없습니다 — userId=%d".formatted(user.getId())));
    List<UserEmail> current = userEmailRepository.findCurrentByUserId(user.getId());
    if (current.size() != 1) {
      throw new IllegalStateException(
          "활성 계정의 현재 이메일 행이 %d개입니다 — userId=%d".formatted(current.size(), user.getId()));
    }
    return new UserProfileResult(
        profile.getNickname(), profile.getNicknameCode(), current.getFirst().getEmail());
  }

  /**
   * 계정의 현재 이메일 행 — 회원 문의가 접수 시점에 가리킬 행이다.
   *
   * <p>빈 값을 돌려주는 것은 불변식이 깨진 상태이고, 그때 무엇을 할지는 호출부가 정한다 — 표시 조회는 500 으로 드러내고, 접수는 접수를 세우지 않는다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public Optional<CurrentEmailResult> findCurrentEmail(CurrentEmailQuery query) {
    List<UserEmail> current = userEmailRepository.findCurrentByUserId(query.userId());
    return current.size() == 1
        ? Optional.of(new CurrentEmailResult(current.getFirst().getId()))
        : Optional.empty();
  }

  /**
   * 계정 생성 — {@code users} + {@code user_profiles} + {@code credential} + 현재 이메일 행을 호출부(가입 확정)의
   * 트랜잭션에서 만든다(§6 D-2 · D-11). 이메일 행은 자격 증명 id를 가리키므로 자격 증명 뒤에 만든다.
   *
   * <p><b>중복 방어는 조회 검사 하나다</b>(2026-07-25 개정 — §6 D-1): credential에 활성 유니크 인덱스가 없어졌기 때문이다(탈퇴 행이 30일
   * 남아 같은 쌍이 공존한다). 티켓 재사용(케이스 11)은 이 검사가 잡고, 동시 가입 경합(케이스 26)의 검사→INSERT 창은 ARCH §7이 수용한 리스크다.
   *
   * <p>프로필은 본문의 생년월일 하나로 생성된다 — 표시 이름·식별 코드는 프로필 서비스가 발급하고, 국가·성별은 가입 확정이 결정해 넘긴 값이다.
   */
  @Transactional(transactionManager = "transactionManager")
  public AccountResult register(RegisterAccountCommand command) {
    if (credentialRepository.findActive(command.provider(), command.providerUserId()).isPresent()) {
      throw new AlreadyRegisteredException("이미 가입된 소셜 계정입니다.");
    }

    Instant now = clock.instant();
    User user =
        userRepository.save(
            User.register(issueUid(now), command.name(), command.profileImageUrl(), now));
    userProfileService.create(user, valuesOf(command.profile()));
    Credential credential =
        credentialRepository.save(
            Credential.issue(user, command.provider(), command.providerUserId()));
    userEmailRepository.save(
        UserEmail.issue(user, credential, command.email(), command.emailVerified(), now));
    return new AccountResult(user.getId(), user.getUid());
  }

  /**
   * 로그인 동기화 — 이름·사진과 이메일 행을 한 트랜잭션에서 갱신한다. 콜백 ⓐ의 부수효과라 계정이 사라졌으면 조용히 넘긴다(로그인 자체를 막을 이유가 아니다).
   *
   * <p>이 트랜잭션이 실패해도 로그인은 진행된다 — 호출부가 예외를 삼키는 best-effort다({@code OAuthLoginService}).
   */
  @Transactional(transactionManager = "transactionManager")
  public void syncProfile(SyncProfileCommand command) {
    userRepository
        .findByIdAndDeletedAtIsNull(command.userId())
        .ifPresent(
            user -> {
              Instant now = clock.instant();
              user.syncProfile(command.name(), command.profileImageUrl(), now);
              syncEmail(user, command, now);
            });
  }

  /**
   * 탈퇴 — 세팅하는 것은 {@code users.deleted_at} 하나다(§6 D-1 · 케이스 23).
   *
   * <p>{@code credential}·{@code user_profiles}·읽음 이력 두 축은 자체 상태 컬럼 없이 부모를 따르므로 갱신 대상이 아니다. 실제 파기는
   * 30일 스케줄러 몫이고 이 슬라이스 범위 밖이다(D-15 7항).
   */
  @Transactional(transactionManager = "transactionManager")
  public void withdraw(WithdrawAccountCommand command) {
    User user =
        userRepository
            .findByIdAndDeletedAtIsNull(command.userId())
            .orElseThrow(() -> new UnauthenticatedException("활성 계정이 아닙니다."));
    user.withdraw(clock.instant());
  }

  /**
   * 이메일 행 동기화 — 주소가 같으면 인증 여부를 올리기만 하고, 다르면 현재 행을 옛 행으로 돌린 뒤 새 현재 행을 세운다. 현재 행이 없으면 새로 만든다.
   *
   * <p>같은 주소에서 인증 여부가 내려가거나 빠진 응답은 무시하고 경고만 남긴다 — 같은 주소의 인증이 취소되는 경로는 사실상 없어 응답 오류로 본다. 경고에는 계정 내부
   * id만 싣는다.
   *
   * <p>옛 행의 교체 표시를 새 행 INSERT 전에 flush한다. Hibernate는 flush 때 INSERT를 UPDATE보다 먼저 보내므로, 그대로 두면 교체
   * 시각이 찍히기 전에 새 현재 행이 들어가 자격 증명당 현재 행 하나를 지키는 부분 유니크 인덱스에 걸린다.
   */
  private void syncEmail(User user, SyncProfileCommand command, Instant now) {
    Credential credential =
        credentialRepository
            .findByUserId(user.getId())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "자격 증명이 없는 활성 계정입니다 — userId=%d".formatted(user.getId())));
    Optional<UserEmail> current = userEmailRepository.findCurrentByCredentialId(credential.getId());

    if (current.isPresent() && current.get().getEmail().equals(command.email())) {
      UserEmail row = current.get();
      if (command.emailVerified()) {
        row.upgradeVerified(now);
      } else if (row.isVerified()) {
        log.warn("같은 주소의 인증 여부 하향·누락 응답을 무시한다 — userId={}", user.getId());
      }
      row.markSynced(now);
      return;
    }

    current.ifPresent(
        row -> {
          row.markReplaced(now);
          userEmailRepository.flush();
        });
    userEmailRepository.save(
        UserEmail.issue(user, credential, command.email(), command.emailVerified(), now));
  }

  /**
   * {@code uid} 발급 — 유니크 충돌이면 새 값으로 다시 뽑는다(§6 D-10).
   *
   * <p>제약 위반을 받아 재시도하지 않고 미리 조회하는 이유는 닉네임 코드와 같다({@code UserProfileService}) — 위반은 flush 시점에 나고 그때
   * 트랜잭션은 이미 실패다. UUID v7 공간에서 이 루프가 두 번 도는 일은 실측상 없다.
   */
  private UUID issueUid(Instant now) {
    for (int attempt = 0; attempt < MAX_UID_ATTEMPTS; attempt++) {
      UUID candidate = UuidV7.next(now);
      if (!userRepository.existsByUid(candidate)) {
        return candidate;
      }
    }
    throw new IllegalStateException("uid 발급에 %d회 실패했습니다.".formatted(MAX_UID_ATTEMPTS));
  }

  /**
   * 거절 사유 — 회원이면 지움 여부와 관계없이 {@code MEMBER}, 지운 시스템 계정이면 {@code DELETED}다.
   *
   * <p>지우지 않은 시스템 계정이 여기 오는 것은 두 조회 사이에 어드민이 막 만든 때뿐이라, 판정 시점의 「없음」으로 둔다.
   */
  private static Verdict rejectionOf(UserKindStateRow row) {
    if (row.kind() != UserKind.SYSTEM) {
      return Verdict.MEMBER;
    }
    return row.deletedAt() != null ? Verdict.DELETED : Verdict.NOT_FOUND;
  }

  private UserProfile.Values valuesOf(RegisterAccountCommand.Profile profile) {
    return new UserProfile.Values(
        profile.birthDate(), profile.countryCode(), profile.gender(), profile.nicknameLanguage());
  }
}
