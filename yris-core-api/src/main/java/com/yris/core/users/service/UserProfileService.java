package com.yris.core.users.service;

import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.users.dto.interdomain.command.IssueGuestIdentityCommand;
import com.yris.core.users.dto.interdomain.command.UpdateProfileCommand;
import com.yris.core.users.dto.interdomain.query.DisplayNamesByUserIdsQuery;
import com.yris.core.users.dto.interdomain.query.DisplayNamesQuery;
import com.yris.core.users.dto.interdomain.query.ProfileDetailQuery;
import com.yris.core.users.dto.interdomain.result.DisplayNameResult;
import com.yris.core.users.dto.interdomain.result.GuestIdentityResult;
import com.yris.core.users.dto.interdomain.result.GuestNicknameResult;
import com.yris.core.users.dto.interdomain.result.MemberDisplayNameResult;
import com.yris.core.users.dto.interdomain.result.ProfileDetailResult;
import com.yris.core.users.dto.interdomain.result.ProfileSaveResult;
import com.yris.core.users.entity.Credential;
import com.yris.core.users.entity.NicknameAiReview;
import com.yris.core.users.entity.User;
import com.yris.core.users.entity.UserEmail;
import com.yris.core.users.entity.UserProfile;
import com.yris.core.users.exception.NicknameChangeCooldownException;
import com.yris.core.users.exception.NicknameRejectedException;
import com.yris.core.users.moderation.NicknameModerator;
import com.yris.core.users.moderation.Verdict;
import com.yris.core.users.nickname.NicknameCodes;
import com.yris.core.users.nickname.NicknameGenerator;
import com.yris.core.users.repository.CredentialRepository;
import com.yris.core.users.repository.NicknameAiReviewRepository;
import com.yris.core.users.repository.UserEmailRepository;
import com.yris.core.users.repository.UserProfileRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 프로필 생성·일괄 조회·일괄 수정 (ARCH §4 ⑨ · §6 D-11 · FR-18~20).
 *
 * <p>{@code users}의 계정 수명주기와 갈라 둔 이유는 소유가 다르기 때문이 아니라(같은 도메인이다) <b>수정 표면이 다르기</b> 때문이다: 계정은 OAuth가
 * 갱신하고 프로필은 사용자가 일괄 교체한다. 닉네임 코드 발급도 여기 한 곳에서만 일어난다(FR-20).
 *
 * <p>일괄 교체만 트랜잭션 경계를 애노테이션이 아니라 {@link TransactionTemplate} 둘로 연다 — 거절 시도 한도(Redis)와 닉네임 AI 판정(외부
 * HTTP)을 두 트랜잭션 사이, 곧 트랜잭션 밖에서 보기 위해서다({@link #replaceProfile}). 판정 점수({@code nickname_ai_review})는
 * 뒤쪽 쓰기 트랜잭션이 프로필 교체와 함께 쓴다.
 */
@Slf4j
@Service
public class UserProfileService {

  /** 닉네임 코드 재발급 상한 — 초과하면 500이다(SPEC §3, 실측상 도달 불가). */
  private static final int MAX_CODE_ATTEMPTS = 5;

  private final UserProfileRepository userProfileRepository;
  private final UserEmailRepository userEmailRepository;
  private final CredentialRepository credentialRepository;
  private final NicknameAiReviewRepository nicknameAiReviewRepository;
  private final NicknameModerator nicknameModerator;
  private final NicknameAiJudge nicknameAiJudge;
  private final NicknameAttemptLimit nicknameAttemptLimit;
  private final NicknameAiProperties nicknameAiProperties;
  private final NicknameGenerator nicknameGenerator;
  private final Clock clock;
  private final TransactionTemplate readTransaction;
  private final TransactionTemplate writeTransaction;

  public UserProfileService(
      UserProfileRepository userProfileRepository,
      UserEmailRepository userEmailRepository,
      CredentialRepository credentialRepository,
      NicknameAiReviewRepository nicknameAiReviewRepository,
      NicknameModerator nicknameModerator,
      NicknameAiJudge nicknameAiJudge,
      NicknameAttemptLimit nicknameAttemptLimit,
      NicknameAiProperties nicknameAiProperties,
      NicknameGenerator nicknameGenerator,
      @Qualifier("transactionManager") PlatformTransactionManager transactionManager,
      Clock clock) {
    this.userProfileRepository = userProfileRepository;
    this.userEmailRepository = userEmailRepository;
    this.credentialRepository = credentialRepository;
    this.nicknameAiReviewRepository = nicknameAiReviewRepository;
    this.nicknameModerator = nicknameModerator;
    this.nicknameAiJudge = nicknameAiJudge;
    this.nicknameAttemptLimit = nicknameAttemptLimit;
    this.nicknameAiProperties = nicknameAiProperties;
    this.nicknameGenerator = nicknameGenerator;
    this.clock = clock;
    this.readTransaction = new TransactionTemplate(transactionManager);
    this.readTransaction.setReadOnly(true);
    this.writeTransaction = new TransactionTemplate(transactionManager);
  }

  /**
   * 가입 트랜잭션의 프로필 생성 — 호출부({@code UserService#register})의 트랜잭션에 참여한다.
   *
   * <p>활성 {@code users} 행은 생성 시점에 반드시 프로필 행을 갖는다(§4 불변식) — 그래서 이 호출이 빠질 수 있는 분기를 만들지 않는다.
   *
   * <p>이름은 <b>언제나</b> 발급한다. 가입 계약에 닉네임 입력 자리가 없어졌으므로 "받았으면 쓰고 아니면 비운다"는 분기 자체가 없다. 발급 이름은 판정을 타지
   * 않는다 — 낱말 풀을 우리가 고르고, 그 풀은 기동 시 한 번 목록에 걸어 봤다.
   */
  @Transactional(transactionManager = "transactionManager")
  public void create(User user, UserProfile.Values values) {
    String nickname = nicknameGenerator.issue(values.nicknameLanguage());
    userProfileRepository.save(
        UserProfile.create(user, values, nickname, issueNicknameCode(nickname), clock.instant()));
  }

  /**
   * 비회원 신원 발급 — 번호·이름·식별 코드를 만들기만 하고 어디에도 저장하지 않는다.
   *
   * <p>가입과 같은 발급기를 쓴다 — 비회원 이름도 같은 낱말 풀에서 나와야 회원과 섞인 방에서 한 규칙으로 읽힌다. 식별 코드의 유일성은 보지 않는다. 행이 없어
   * {@code (nickname, nickname_code)} 유일 제약이 닿지 않고, 표시가 겹쳐도 같이보기 서버는 번호로 사람을 가른다.
   */
  public GuestIdentityResult issueGuestIdentity(IssueGuestIdentityCommand command) {
    GuestNicknameResult name = issueGuestNickname(command);
    return new GuestIdentityResult(
        UuidV7.next(clock.instant()), name.nickname(), name.nicknameCode());
  }

  /** 비회원 이름만 새로 발급한다 — 같이보기 서버가 비회원이 처음 들어오는 방마다 부른다. 신원 발급과 같은 발급기·같은 규칙이고 저장하지 않는다. */
  public GuestNicknameResult issueGuestNickname(IssueGuestIdentityCommand command) {
    return new GuestNicknameResult(
        nicknameGenerator.issue(command.nicknameLanguage()),
        NicknameCodes.format(NicknameCodes.issue()));
  }

  /**
   * 프로필 일괄 조회 — 계정 정보 3종과 프로필 5종 (ARCH-FDH-209 §4 조회 원천 · LD-1).
   *
   * <p>계정 정보는 세 테이블에서 읽는다: 이름은 이미 적재된 부모 {@code users}, 이메일은 현재 이메일 행, 로그인 수단은 자격 증명. 셋 다 {@code
   * users} 도메인이라 레포지토리로 바로 읽는다.
   *
   * <p>현재 이메일 행이 정확히 하나가 아니거나 자격 증명이 없으면 500으로 드러낸다. 표시 조회({@code UserService#getProfile})와 같은 판단이다
   * — 아무 행이나 골라 응답하면 깨진 불변식이 조용히 묻힌다. 예외 메시지가 그대로 오류 로그가 되므로 계정 내부 id와 행 수만 싣는다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public ProfileDetailResult getProfile(ProfileDetailQuery query) {
    UserProfile profile = activeProfile(query.userId());
    User user = profile.getUser();
    return new ProfileDetailResult(
        new ProfileDetailResult.Account(
            user.getName(), currentEmailOf(user), credentialOf(user).getProvider()),
        profile.getBirthDate(),
        profile.getNickname(),
        profile.getNicknameCode(),
        profile.getGender(),
        profile.getCountryCode());
  }

  /**
   * 다른 서비스용 표시 이름 일괄 조회 — 활성 사용자의 닉네임·코드만 돌려준다.
   *
   * <p>탈퇴 표시가 있거나 없는 식별자는 결과에서 빠지고 오류가 아니다. 호출하는 쪽은 빠진 사용자의 이름을 비워 그린다. 항목 순서는 보장하지 않는다 — 호출자가 식별자로
   * 맵을 만든다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public List<DisplayNameResult> findDisplayNames(DisplayNamesQuery query) {
    return userProfileRepository.findActiveByUids(query.uids()).stream()
        .map(
            profile ->
                new DisplayNameResult(
                    profile.getUser().getUid(), profile.getNickname(), profile.getNicknameCode()))
        .toList();
  }

  /**
   * 같은 서버의 다른 도메인용 표시 이름 일괄 조회 — 내부 계정 번호로 묻고, 활성 사용자의 닉네임과 0 채운 코드만 돌려준다.
   *
   * <p>규칙은 {@link #findDisplayNames}와 같다. 탈퇴 표시가 있거나 없는 번호는 결과에서 빠지고 오류가 아니다. 항목 순서는 보장하지 않는다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public List<MemberDisplayNameResult> findDisplayNamesByUserIds(DisplayNamesByUserIdsQuery query) {
    if (query.userIds().isEmpty()) {
      return List.of();
    }
    return userProfileRepository.findActiveByUserIds(query.userIds()).stream()
        .map(
            profile ->
                new MemberDisplayNameResult(
                    profile.getUser().getId(),
                    profile.getNickname(),
                    NicknameCodes.format(profile.getNicknameCode())))
        .toList();
  }

  /**
   * 프로필 일괄 수정 — 저장된 프로필 5종을 돌려준다(LD-6).
   *
   * <p>전체 교체다. 성별·국가는 웹 경계가 필수로 받으므로 여기 오는 값은 비어 있지 않다(LD-7). 생년월일은 이 계약에 없으므로 <b>손대지 않는다</b>. 닉네임
   * 코드는 <b>닉네임이 실제로 바뀔 때만</b> 재발급한다 — PUT을 같은 본문으로 두 번 보내면 결과가 같아야 하는데(멱등) 매번 새 난수를 뽑으면 그 약속이 깨진다.
   *
   * <p>닉네임 판정도 <b>닉네임이 바뀔 때만</b> 부른다(LD-3). 저장된 닉네임을 다시 검사하지 않는 것이 계약이다 — 매번 부르면 금칙어 목록이 바뀐 뒤 성별만
   * 고쳐도 저장이 막힌다. 가입 경로가 발급하는 이름도 판정을 타지 않는다. 낱말 풀을 우리가 고르기 때문이다.
   *
   * <p>닉네임이 바뀔 때의 순서는 ARCH-FDH-327 §5 그대로다: <b>(1 문자 검사 — 웹 경계) → 2 읽기 트랜잭션 → 3 거절 시도 한도 → 4 12시간
   * 제한 → 5 금칙어·예약어 → 6 AI 판정 → 7 쓰기 트랜잭션의 12시간 재확인</b>. 처음 걸린 단계 하나만 응답하고 뒤를 부르지 않는다 — 제한에 걸린 이름은
   * 판정할 이유가 없고, 금칙어에 걸린 이름으로 외부 API를 부를 이유도 없다.
   *
   * <p><b>스위치</b>({@code yris.users.nickname-ai.enabled})가 꺼져 있으면 3·4·6·7(재확인)과 거절 횟수 +1을 하지
   * 않는다(LD-11). 문자 검사와 금칙어·예약어는 그대로 돈다. 꺼져 있어도 실제로 바뀐 닉네임은 변경 횟수·시각에 센다 — 켜는 순간 그 변경도 12시간 제한에 든다.
   *
   * <p><b>거절 횟수</b>: 5·6단계의 422 뒤에 회원의 거절 횟수를 하나 올린다({@link NicknameAttemptLimit}). 1단계 400은 웹 경계가
   * 센다. 429와 503은 세지 않는다. 올리기에 실패해도 원래 422를 낸다.
   *
   * <p><b>트랜잭션이 둘로 갈린다.</b> 한도 읽기(Redis)와 AI 판정(외부 HTTP)은 DB 트랜잭션 안에서 하지 않는다 — 응답을 기다리는 동안(AI는 최대
   * 5초) 커넥션을 물고 있으면 빠듯한 RDS 연결 수를 저장 요청이 갉아먹는다. 그래서 ① 읽기 트랜잭션에서 프로필을 읽고 ② 트랜잭션 밖에서 한도·제한·판정을 본 뒤 ③
   * 쓰기 트랜잭션에서 행을 잠그고 제한을 다시 확인해 교체한다({@link #replaceLocked}). ③의 재확인이 동시에 온 저장 둘이 함께 제한을 통과하는 틈을
   * 닫는다.
   *
   * <p>응답은 쓰기 트랜잭션 안에서 방금 교체한 엔티티로 만든다. 커밋 뒤 다시 읽으면 그 사이 다른 저장이 끼었을 때 응답이 방금 보낸 값이 아니게 된다.
   *
   * <p><b>AI 점수 행</b>({@code nickname_ai_review} — 어드민 「닉네임 검토」의 원천)도 닉네임이 실제로 바뀌는 저장에서만 ③ 안에서 만진다:
   * 판정이 돌아 통과했으면 새 점수와 질문별 기준값으로 덮어쓰고, 돌지 않았으면(스위치 꺼짐) 지운다({@link #recordAiScores}). 거절된
   * 시도(422·503·429)는 ③까지 오지 않거나, ③에서 걸려도 교체 전에 나가 트랜잭션째 되돌아가므로 행이 그대로다. 같은 닉네임 재저장과 성별·국가만 바꾼 저장도
   * 손대지 않는다. 서버가 발급하는 이름({@link #create})은 판정하지 않으므로 행을 만들지 않는다.
   */
  public ProfileSaveResult replaceProfile(UpdateProfileCommand command) {
    UserProfile current = readTransaction.execute(status -> activeProfile(command.userId()));
    boolean enabled = nicknameAiProperties.enabled();
    AiScores aiScores = null;
    if (!Objects.equals(current.getNickname(), command.nickname())) {
      NicknameAttemptLimitSettings.Limit limit = null;
      if (enabled) {
        limit = nicknameAttemptLimit.check(command.userId());
        rejectDuringCooldown(current, command.userId(), clock.instant());
      }
      try {
        rejectForbiddenNickname(command);
        if (enabled) {
          // 부모 계정은 activeProfile의 활성 검사가 이미 읽었다 — 트랜잭션 밖에서 uid를 꺼내도 지연 로딩이 일어나지 않는다.
          aiScores = judgeByAi(command, current.getUser().getUid());
        }
      } catch (NicknameRejectedException rejected) {
        if (limit != null) {
          nicknameAttemptLimit.countRejection(command.userId(), limit);
        }
        throw rejected;
      }
    }
    AiScores passed = aiScores;
    return writeTransaction.execute(status -> replaceLocked(command, passed, enabled));
  }

  /**
   * 쓰기 트랜잭션의 본문 — 행을 잠그고 제한을 다시 확인한 뒤 교체한다. 외부 호출이 없다.
   *
   * <p>잠근 뒤 다시 읽은 행이 기준이다. 읽기와 쓰기 사이에 같은 사용자의 다른 저장이 커밋됐으면 그 결과(올라간 변경 횟수·시각)를 여기서 본다.
   *
   * <p>그 사이 닉네임이 다른 저장으로 바뀌어, 읽을 때는 "그대로"였던 이 요청이 여기서 변경이 되는 경우가 있다. 이때 보낸 닉네임은 읽을 때 저장돼 있던 값이라 판정을
   * 다시 타지 않는다(저장된 닉네임은 재판정하지 않는다 — LD-3). 변경으로 세고 제한은 확인한다(스위치가 켜져 있을 때). 이 요청에는 점수가 없으므로 AI 점수 행은
   * 지운다 — 남아 있는 행은 끼어든 저장이 쓴 다른 닉네임의 점수다.
   *
   * <p>거꾸로 읽을 때는 변경이라 판정을 탔는데 그 사이 같은 닉네임이 먼저 저장됐으면 여기서는 변경이 아니다. 점수 행은 먼저 저장한 쪽이 이미 썼으므로 손대지 않는다.
   *
   * @param aiScores 이 요청이 판정을 통과시킨 점수. 판정이 돌지 않았으면 {@code null}
   * @param enabled 닉네임 판정 스위치 — 꺼져 있으면 12시간 제한을 다시 보지 않는다(저장과 변경 횟수 셈은 한다)
   */
  private ProfileSaveResult replaceLocked(
      UpdateProfileCommand command, AiScores aiScores, boolean enabled) {
    UserProfile profile = lockedActiveProfile(command.userId());
    Instant now = clock.instant();
    boolean nicknameChanges = !Objects.equals(profile.getNickname(), command.nickname());
    if (nicknameChanges && enabled) {
      rejectDuringCooldown(profile, command.userId(), now);
    }
    UserProfile.Replacement values =
        new UserProfile.Replacement(command.nickname(), command.gender(), command.countryCode());
    profile.replace(values, nicknameCodeFor(profile, values), now);
    if (nicknameChanges) {
      recordAiScores(profile.getId(), command.nickname(), aiScores);
    }
    return new ProfileSaveResult(
        profile.getBirthDate(),
        profile.getNickname(),
        profile.getNicknameCode(),
        profile.getGender(),
        profile.getCountryCode());
  }

  /**
   * 닉네임이 바뀐 저장의 AI 점수 행 — 통과한 점수가 있으면 덮어쓰고(없던 행이면 만든다), 없으면 지운다. 프로필 행을 잠근 쓰기 트랜잭션 안에서만 부른다.
   *
   * <p>덮어쓰면 어드민이 확인해 둔 행도 미확인으로 돌아간다 — 그 확인은 옛 닉네임에 대한 것이다. 지우는 것은 옛 점수가 새 닉네임에 붙지 않게 하기 위해서다. 남겨
   * 두면 검토 화면이 판정받지 않은 이름을 옛 이름의 낮은 점수로 보여 준다.
   */
  private void recordAiScores(Long userProfileId, String nickname, AiScores aiScores) {
    if (aiScores == null) {
      nicknameAiReviewRepository.deleteByUserProfileId(userProfileId);
      return;
    }
    nicknameAiReviewRepository.upsertUnreviewed(
        userProfileId,
        nickname,
        aiScores.inappropriate(),
        aiScores.political(),
        aiScores.impersonation(),
        aiScores.inappropriateThreshold(),
        aiScores.politicalThreshold(),
        aiScores.impersonationThreshold(),
        aiScores.judgedAt());
  }

  /**
   * 닉네임 변경 12시간 제한 — 막혀 있으면 다시 바꿀 수 있는 시각을 싣고 나간다(429).
   *
   * <p>거절된 시도는 세지 않는다. 엔티티를 건드리기 전에 나가므로 셈이 오를 자리가 없다.
   */
  private void rejectDuringCooldown(UserProfile profile, Long userId, Instant now) {
    profile
        .nicknameChangeBlockedUntil(now)
        .ifPresent(
            nextChangeAt -> {
              log.info("닉네임 변경 제한 — userId={}, nextChangeAt={}", userId, nextChangeAt);
              throw new NicknameChangeCooldownException(nextChangeAt);
            });
  }

  /**
   * 저장 직전 닉네임 판정 — 차단이면 엔티티를 건드리기 전에 나간다(FR-15 · SC-8).
   *
   * <p>걸린 낱말은 응답이 아니라 <b>로그</b>로 남긴다. 응답에 실으면 어떤 표기가 걸리는지를 알려 주는 셈이라 목록 탐색에 쓰이고, 로그가 없으면 오탐 신고를 받았을
   * 때 허용 낱말을 무엇으로 추가할지 알 수 없다. 레벨은 요청 요약이라 INFO다. 걸린 목록(금칙어·예약어)과 자판 읽기에서 걸렸는지도 같은 줄에 남긴다 — 응답은 어느
   * 경우든 같은 422다.
   */
  private void rejectForbiddenNickname(UpdateProfileCommand command) {
    Verdict verdict = nicknameModerator.check(command.nickname());
    if (!verdict.rejected()) {
      return;
    }
    log.info(
        "닉네임 판정 차단 — userId={}, nickname={}, matchedList={}, matchedWord={},"
            + " matchedCandidate={}, viaKeyboardReading={}",
        command.userId(),
        command.nickname(),
        verdict.matchedList(),
        verdict.matchedWord(),
        verdict.matchedCandidate(),
        verdict.viaKeyboardReading());
    throw new NicknameRejectedException();
  }

  /**
   * AI 판정 — 차단이면 금칙어 차단과 <b>똑같은</b> 422로 나가고, 통과면 쓰기 트랜잭션이 남길 점수를 돌려준다. 어느 층에서 걸렸는지 응답에 드러내지 않는다.
   *
   * <p>차단의 확률·거부 여부는 금칙어 차단의 걸린 낱말처럼 로그에만 남긴다. 판정을 받지 못하면 {@link NicknameAiJudge}가 503을 던지고 저장은
   * 일어나지 않는다.
   *
   * <p>스위치가 켜져 있을 때만 부른다. 판정 시각은 판정이 돌아온 직후 이 서비스의 {@link Clock}으로 잰다. 쓰기 트랜잭션의 시각을 쓰지 않는 것은 그 사이
   * 같은 회원의 다른 저장이 행 잠금을 쥐고 있으면 기다린 만큼 뒤로 밀리기 때문이다 — 점수는 판정이 끝난 순간의 것이다. 판정기 안의 시각(Langfuse 기록의 끝
   * 시각)을 쓰지 않는 것은 그쪽이 시스템 시계라 주입할 수 없어서다 — 이 서비스의 다른 시각(변경 제한·{@code updated_at})과 같은 시계를 봐야 테스트가
   * 시각을 고정할 수 있다.
   *
   * <p>{@code uid}는 판정기의 Langfuse 기록에만 실린다 — 외부 관측 도구에는 대외 노출 식별자만 내보낸다(§6 D-10). 내부 번호({@code
   * users.id})는 기록 ID 장부({@code nickname_ai_trace})에만 쓰인다.
   *
   * @return 통과한 판정의 점수. 판정기가 꺼져 있어 부르지 않았으면 {@code null}
   */
  private AiScores judgeByAi(UpdateProfileCommand command, UUID uid) {
    NicknameAiJudge.Assessment assessment =
        nicknameAiJudge.judge(command.nickname(), uid, command.userId());
    return switch (assessment.outcome()) {
      case PASSED -> AiScores.of(assessment, clock.instant());
      case DISABLED -> null;
      case REJECTED -> {
        log.info(
            "닉네임 AI 판정 차단 — userId={}, nickname={}, {}",
            command.userId(),
            command.nickname(),
            assessment.describe());
        throw new NicknameRejectedException();
      }
      case UNAVAILABLE ->
          // judge가 이 결과를 503 예외로 바꿔 던지므로 여기 올 수 없다.
          throw new IllegalStateException("판정기가 판정 불가를 돌려줬다: cause=" + assessment.cause());
    };
  }

  /**
   * 인증 필터의 활성 검사(§6 D-1)를 이미 통과한 요청만 여기 오지만, 서비스 레이어에서도 부모의 상태를 확인한다 — 탈퇴 계정의 프로필이 조회·수정되는 경로를 남기지
   * 않기 위해서다.
   */
  private UserProfile activeProfile(Long userId) {
    UserProfile profile =
        userProfileRepository
            .findByUserId(userId)
            .orElseThrow(() -> new UnauthenticatedException("활성 계정이 아닙니다."));
    if (!profile.getUser().isActive()) {
      throw new UnauthenticatedException("활성 계정이 아닙니다.");
    }
    return profile;
  }

  /** {@link #activeProfile}의 잠금판 — 쓰기 트랜잭션 안에서만 부른다. 부모는 잠그지 않고 지연 로딩으로 읽는다. */
  private UserProfile lockedActiveProfile(Long userId) {
    UserProfile profile =
        userProfileRepository
            .findByUserIdForUpdate(userId)
            .orElseThrow(() -> new UnauthenticatedException("활성 계정이 아닙니다."));
    if (!profile.getUser().isActive()) {
      throw new UnauthenticatedException("활성 계정이 아닙니다.");
    }
    return profile;
  }

  /** 계정의 현재 이메일 — 정확히 한 행이어야 한다. 0개·2개 이상은 불변식이 깨진 상태라 500으로 드러낸다. */
  private String currentEmailOf(User user) {
    List<UserEmail> current = userEmailRepository.findCurrentByUserId(user.getId());
    if (current.size() != 1) {
      throw new IllegalStateException(
          "활성 계정의 현재 이메일 행이 %d개입니다 — userId=%d".formatted(current.size(), user.getId()));
    }
    return current.getFirst().getEmail();
  }

  /** 계정의 자격 증명 — 계정당 하나가 불변식이다. 없으면 500으로 드러낸다. */
  private Credential credentialOf(User user) {
    return credentialRepository
        .findByUserId(user.getId())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "자격 증명이 없는 활성 계정입니다 — userId=%d".formatted(user.getId())));
  }

  /**
   * 닉네임이 그대로면 기존 코드를 유지한다 — 저장·변경 시에만 (재)발급이다.
   *
   * <p>국가만 바뀐 경우도 유지다. 코드에 국가가 들어 있지 않아 국가를 따라 맞출 것이 아예 없다 — 남에게 알려 준 식별 코드는 닉네임을 바꿀 때만 달라진다.
   */
  private Long nicknameCodeFor(UserProfile profile, UserProfile.Replacement values) {
    if (Objects.equals(profile.getNickname(), values.nickname())) {
      return profile.getNicknameCode();
    }
    return issueNicknameCode(values.nickname());
  }

  /**
   * {@code UNIQUE (nickname, nickname_code)} 충돌이면 새 난수로 다시 뽑는다.
   *
   * <p>제약 위반을 받아 재시도하지 않고 <b>미리 조회</b>하는 이유: 위반은 flush 시점에 나는데 그때 트랜잭션은 이미 실패라 같은 트랜잭션 안에서 다시 넣을 수
   * 없다. 남는 경합 창(조회→INSERT 사이)은 6자리 난수 공간에서 무시할 수준이고, 계정 유일성 검사가 같은 성질의 창을 이미 수용한다.
   *
   * <p>상한을 넘기면 던진다 — 가입 경로에서는 그 예외가 트랜잭션 전체를 되돌려 반쪽 계정을 남기지 않는다.
   */
  private Long issueNicknameCode(String nickname) {
    for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
      long code = NicknameCodes.issue();
      if (!userProfileRepository.existsByNicknameAndNicknameCode(nickname, code)) {
        return code;
      }
    }
    throw new IllegalStateException(
        "닉네임 코드 발급에 %d회 실패했습니다: nickname=%s".formatted(MAX_CODE_ATTEMPTS, nickname));
  }

  /**
   * AI 판정을 통과한 점수 — 쓰기 트랜잭션이 {@code nickname_ai_review}에 옮겨 적는다. 판정 당시 질문별 기준값 셋과 판정 시각을 함께 든다.
   *
   * <p>확률은 판정이 끝난 자리에서 칸의 자릿수로 바꾼다. 바꾸는 규칙(점수는 버림, 기준값은 자릿수만 맞춤)은 표의 것이라 엔티티가 든다({@link
   * NicknameAiReview#scoreOf}).
   *
   * <p>기준값은 그 판정이 쓴 질문별 기준값 셋이다(ARCH-FDH-327 LD-4) — 검토 화면이 점수 칸마다 자기 질문의 기준값으로 색을 정한다. 판정기에 지금 값을
   * 다시 묻지 않는 것은 그 사이 어드민이 값을 바꿨으면 이 판정과 다른 값이 남기 때문이다.
   */
  private record AiScores(
      BigDecimal inappropriate,
      BigDecimal political,
      BigDecimal impersonation,
      BigDecimal inappropriateThreshold,
      BigDecimal politicalThreshold,
      BigDecimal impersonationThreshold,
      Instant judgedAt) {

    /** 통과한 판정에서 만든다 — 통과한 판정은 세 질문 모두 확률이 있고, 판정이 쓴 기준값 묶음이 있다. */
    static AiScores of(NicknameAiJudge.Assessment passed, Instant judgedAt) {
      NicknameAiThresholds.Snapshot thresholds = passed.thresholds();
      return new AiScores(
          NicknameAiReview.scoreOf(passed.probabilityOf(NicknameAiJudge.INAPPROPRIATE_QUESTION)),
          NicknameAiReview.scoreOf(passed.probabilityOf(NicknameAiJudge.POLITICAL_QUESTION)),
          NicknameAiReview.scoreOf(passed.probabilityOf(NicknameAiJudge.IMPERSONATION_QUESTION)),
          NicknameAiReview.thresholdOf(thresholds.inappropriate().value()),
          NicknameAiReview.thresholdOf(thresholds.political().value()),
          NicknameAiReview.thresholdOf(thresholds.impersonation().value()),
          judgedAt);
    }
  }
}
