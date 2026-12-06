package com.yris.admin.member.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.crossdb.core.entity.NicknameAiReview;
import com.yris.admin.crossdb.core.entity.UserProfile;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberStateRow;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult;
import com.yris.admin.member.exception.MemberException;
import com.yris.admin.member.service.NicknameReviewRequestValidator.ValidatedConfirm;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 「문제없음 확인」의 쓰기 경계 — admin 트랜잭션 안에 core 트랜잭션을 연다({@link MemberNicknameWriter}와 같은 모양).
 *
 * <p>순서: admin 시작 → core 시작 → {@code users} 잠금(없음·탈퇴 404) → {@code user_profiles} 잠금 → {@code
 * nickname_ai_review} 잠금(없음 404) → 점수 닉네임 비교(다르면 409) → 이미 확인됨이면 그대로 → 아니면 조건부 UPDATE → 확인 기록
 * INSERT(admin) → 갱신된 행 다시 읽기 → core 커밋 → admin 커밋.
 *
 * <p><strong>잠금 순서는 닉네임 변경과 같다</strong>({@code users} → {@code user_profiles} → 이 표). 회원 본인
 * 저장(core-api)은 프로필을 잠근 뒤 이 표를 쓰므로, 모든 쓰기 경로가 같은 순서의 부분열로 잠가 서로 교착하지 않는다. 프로필 잠금은 확인 자체에는 필요 없지만
 * 순서를 한 줄로 두려고 건다(잠금 시간은 한 요청 안의 몇 ms 다).
 *
 * <p>이미 확인된 행에 같은 점수 닉네임으로 다시 오면 아무것도 바꾸지 않고 그 행을 돌려준다(멱등) — 처음 확인한 사람·시각·경로를 덮어쓰지 않고 기록도 남기지 않는다.
 *
 * <p>남는 틈은 닉네임 변경과 같은 하나다: core 커밋 뒤 admin 커밋 실패. 확인은 이미 커밋돼 되돌릴 수 없으므로 200 을 주고 ERROR 로그와 카운터
 * {@value AuditRecorder#FAILURE_METER}(태그 {@code target_type=users})를 올린다. 로그에는 동사·행위자·{@code
 * users.id}·예외 클래스만 쓴다.
 */
@Service
public class NicknameReviewWriter {

  private static final Logger LOG = LoggerFactory.getLogger(NicknameReviewWriter.class);

  private final MemberRepository memberRepository;
  private final UserProfileRepository userProfileRepository;
  private final NicknameAiReviewRepository nicknameAiReviewRepository;
  private final AuditLogWriter auditLogWriter;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final TransactionTemplate adminTransaction;
  private final TransactionTemplate coreTransaction;

  public NicknameReviewWriter(
      MemberRepository memberRepository,
      UserProfileRepository userProfileRepository,
      NicknameAiReviewRepository nicknameAiReviewRepository,
      AuditLogWriter auditLogWriter,
      MeterRegistry meterRegistry,
      Clock clock,
      @Qualifier("transactionManager") PlatformTransactionManager adminTransactionManager,
      @Qualifier("coreTransactionManager") PlatformTransactionManager coreTransactionManager) {
    this.memberRepository = memberRepository;
    this.userProfileRepository = userProfileRepository;
    this.nicknameAiReviewRepository = nicknameAiReviewRepository;
    this.auditLogWriter = auditLogWriter;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.adminTransaction = new TransactionTemplate(adminTransactionManager);
    this.coreTransaction = new TransactionTemplate(coreTransactionManager);
  }

  /**
   * 확인 한 번.
   *
   * @throws MemberException 회원이 없거나 탈퇴했거나 판정 행이 없으면 {@code nickname-review-not-found}, 점수 닉네임이 화면이
   *     본 값과 다르면 {@code nickname-review-stale}
   */
  public NicknameReviewRowResult confirm(ValidatedConfirm confirm) {
    AtomicBoolean coreCommitted = new AtomicBoolean(false);
    AtomicReference<Applied> applied = new AtomicReference<>();
    try {
      adminTransaction.executeWithoutResult(
          adminStatus -> {
            applied.set(coreTransaction.execute(coreStatus -> apply(confirm)));
            coreCommitted.set(true);
          });
    } catch (RuntimeException exception) {
      if (!coreCommitted.get()) {
        throw exception;
      }
      if (applied.get().recorded()) {
        // core 커밋 뒤 admin 커밋 실패 — 확인은 남았고 기록은 없다. 되돌릴 수 없으니 성공으로 답하고 알린다.
        LOG.error(
            "감사 기록 실패 — 닉네임 확인은 유지된다. action={} actor={} userId={} exception={}",
            MemberAuditActions.ACTION_NICKNAME_REVIEW_CONFIRM,
            confirm.actorName(),
            applied.get().userId(),
            exception.getClass().getName());
        meterRegistry
            .counter(AuditRecorder.FAILURE_METER, "target_type", MemberAuditActions.TARGET_TYPE)
            .increment();
      }
    }
    return applied.get().row();
  }

  /**
   * core 트랜잭션 안의 본문 — 잠금 순서는 {@code users} → {@code user_profiles} → {@code nickname_ai_review}.
   */
  private Applied apply(ValidatedConfirm confirm) {
    MemberStateRow member =
        memberRepository
            .lockStateByUid(confirm.uid())
            .orElseThrow(MemberException::nicknameReviewNotFound);
    if (member.getDeletedAt() != null) {
      throw MemberException.nicknameReviewNotFound();
    }
    long userId = member.getId();
    UserProfile profile =
        userProfileRepository
            .findByUserIdForUpdate(userId)
            .orElseThrow(
                () ->
                    new IllegalStateException("활성 회원의 프로필 행이 없습니다 — userId=%d".formatted(userId)));
    long profileId = profile.getId();
    NicknameAiReview review =
        nicknameAiReviewRepository
            .findByUserProfileIdForUpdate(profileId)
            .orElseThrow(MemberException::nicknameReviewNotFound);
    if (!review.getNickname().equals(confirm.judgedNickname())) {
      throw MemberException.nicknameReviewStale();
    }
    if (review.isReviewed()) {
      return new Applied(userId, false, read(profileId));
    }

    int updated =
        nicknameAiReviewRepository.confirm(
            profileId, confirm.judgedNickname(), clock.instant(), confirm.actorName());
    if (updated != 1) {
      // 잠금 아래에서 미확인·같은 닉네임을 봤으므로 닿을 수 없다 — 닿았다면 잠금이 빠진 것이다.
      throw new IllegalStateException(
          "잠근 판정 행을 확인하지 못했습니다 — userProfileId=%d, updated=%d".formatted(profileId, updated));
    }

    auditLogWriter.write(
        new RecordAuditCommand(
            confirm.actorName(),
            MemberAuditActions.ACTION_NICKNAME_REVIEW_CONFIRM,
            MemberAuditActions.TARGET_TYPE,
            userId,
            confirm.uid().toString(),
            detail(review)));
    return new Applied(userId, true, read(profileId));
  }

  /** 갱신된 한 줄 — 같은 트랜잭션에서 DB 값을 다시 읽어 목록과 같은 모양으로 만든다. */
  private NicknameReviewRowResult read(long profileId) {
    return nicknameAiReviewRepository
        .findRow(profileId)
        .map(NicknameReviewReader::toResult)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "잠근 판정 행을 다시 읽지 못했습니다 — userProfileId=%d".formatted(profileId)));
  }

  /**
   * 확인 행 {@code detail} — 무엇을 보고 확인했는지. 키 순서는 {@code judgedNickname}·{@code judgedAt}·세 점수·{@code
   * thresholds}({@code inappropriate}·{@code political}·{@code impersonation})다. 시각은 ISO 문자열,
   * 점수·기준값은 DB 값 그대로의 숫자다.
   */
  private static Map<String, Object> detail(NicknameAiReview review) {
    Map<String, Object> thresholds = new LinkedHashMap<>();
    thresholds.put("inappropriate", review.getInappropriateThreshold());
    thresholds.put("political", review.getPoliticalThreshold());
    thresholds.put("impersonation", review.getImpersonationThreshold());
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("judgedNickname", review.getNickname());
    detail.put("judgedAt", review.getJudgedAt().toString());
    detail.put("inappropriate", review.getInappropriate());
    detail.put("political", review.getPolitical());
    detail.put("impersonation", review.getImpersonation());
    detail.put("thresholds", thresholds);
    return detail;
  }

  /**
   * core 에 반영된 확인.
   *
   * @param recorded 기록 행을 넣었는가 — 멱등 응답이면 거짓이고, 그때는 admin 커밋 실패에도 잃은 것이 없다
   */
  private record Applied(long userId, boolean recorded, NicknameReviewRowResult row) {}
}
