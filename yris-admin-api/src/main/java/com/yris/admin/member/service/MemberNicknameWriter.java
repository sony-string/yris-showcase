package com.yris.admin.member.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.crossdb.core.entity.UserProfile;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberStateRow;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.result.MemberNicknameChangeResult;
import com.yris.admin.member.exception.MemberException;
import com.yris.admin.member.service.MemberReader.MemberState;
import com.yris.admin.member.service.MemberRequestValidator.ValidatedChange;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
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
 * 닉네임 변경의 쓰기 경계 — admin 트랜잭션 안에 core 트랜잭션을 연다(LD-6 · SPEC §5.3).
 *
 * <p>순서: admin 시작 → core 시작 → {@code users} 잠금(없음·탈퇴 404) → {@code user_profiles} 잠금(기대값과 다르면 409)
 * → 코드 발급 → 조건부 UPDATE → 닉네임 판정 행 확인됨({@code nickname_ai_review}) → 변경 기록 INSERT(admin) → core 커밋 →
 * admin 커밋. 기록 행의 id가 IDENTITY라 INSERT가 {@code save} 때 바로 나가고, 실패하면 그 예외가 core를 되돌린다 — 그래서 core 커밋
 * 전의 어떤 실패도 두 DB 어디에도 흔적을 남기지 않는다.
 *
 * <p><strong>어드민이 바꾼 닉네임은 확인된 것으로 친다</strong>(닉네임 검토). 그 회원의 판정 행이 있으면 같은 core 트랜잭션에서 {@code
 * REVIEWED}·{@code NICKNAME_CHANGE}로 바꾸고, 없으면 아무것도 하지 않는다. 판정 행 잠금은 {@code users} → {@code
 * user_profiles} 뒤 셋째다 — 회원 본인 저장(core-api)도 프로필을 잠근 뒤 이 행을 쓰므로 순서가 뒤집히지 않는다. 응답·기록 행은 바뀌지 않는다(확인됨이
 * 된 사실은 변경 기록 한 줄이 덮는다).
 *
 * <p>남는 틈은 하나다: core 커밋 뒤 admin 커밋 실패. 변경은 이미 커밋돼 되돌릴 수 없으므로 200을 주고 ERROR 로그와 카운터 {@value
 * AuditRecorder#FAILURE_METER}(태그 {@code target_type=users})를 올린다(ARCH-FDH-294 §7). 로그에는
 * 동사·행위자·{@code users.id}·예외 클래스만 쓴다 — 닉네임·사유·uid 는 쓰지 않는다.
 *
 * <p>경계를 애노테이션이 아니라 {@link TransactionTemplate} 둘로 여는 것은 한 {@code @Transactional}에 두 DB 쓰기를 넣지 않기
 * 위해서이고 ({@code cross-database.md} §4-4 1항), «core 커밋을 마쳤는가»를 이 클래스가 알아야 마지막 틈을 가를 수 있어서다.
 */
@Service
public class MemberNicknameWriter {

  private static final Logger LOG = LoggerFactory.getLogger(MemberNicknameWriter.class);

  private final MemberRepository memberRepository;
  private final UserProfileRepository userProfileRepository;
  private final NicknameAiReviewRepository nicknameAiReviewRepository;
  private final AuditLogWriter auditLogWriter;
  private final NicknameRules nicknameRules;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final TransactionTemplate adminTransaction;
  private final TransactionTemplate coreTransaction;

  public MemberNicknameWriter(
      MemberRepository memberRepository,
      UserProfileRepository userProfileRepository,
      NicknameAiReviewRepository nicknameAiReviewRepository,
      AuditLogWriter auditLogWriter,
      NicknameRules nicknameRules,
      MeterRegistry meterRegistry,
      Clock clock,
      @Qualifier("transactionManager") PlatformTransactionManager adminTransactionManager,
      @Qualifier("coreTransactionManager") PlatformTransactionManager coreTransactionManager) {
    this.memberRepository = memberRepository;
    this.userProfileRepository = userProfileRepository;
    this.nicknameAiReviewRepository = nicknameAiReviewRepository;
    this.auditLogWriter = auditLogWriter;
    this.nicknameRules = nicknameRules;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.adminTransaction = new TransactionTemplate(adminTransactionManager);
    this.coreTransaction = new TransactionTemplate(coreTransactionManager);
  }

  /**
   * 변경 한 번.
   *
   * @throws MemberException 회원이 없으면 {@code member-not-found}, 탈퇴했으면 {@code member-withdrawn},
   *     닉네임·코드가 기대값과 다르면 {@code member-nickname-changed}
   */
  public MemberNicknameChangeResult change(ValidatedChange change) {
    AtomicBoolean coreCommitted = new AtomicBoolean(false);
    AtomicReference<Applied> applied = new AtomicReference<>();
    try {
      adminTransaction.executeWithoutResult(
          adminStatus -> {
            applied.set(coreTransaction.execute(coreStatus -> apply(change)));
            coreCommitted.set(true);
          });
    } catch (RuntimeException exception) {
      if (!coreCommitted.get()) {
        throw exception;
      }
      // core 커밋 뒤 admin 커밋 실패 — 변경은 남았고 기록은 없다. 되돌릴 수 없으니 성공으로 답하고 알린다.
      LOG.error(
          "감사 기록 실패 — 닉네임 변경은 유지된다. action={} actor={} userId={} exception={}",
          MemberAuditActions.ACTION_NICKNAME_CHANGE,
          change.actorName(),
          applied.get().userId(),
          exception.getClass().getName());
      meterRegistry
          .counter(AuditRecorder.FAILURE_METER, "target_type", MemberAuditActions.TARGET_TYPE)
          .increment();
    }
    return applied.get().result();
  }

  /**
   * core 트랜잭션 안의 본문 — 잠금 순서는 {@code users} → {@code user_profiles}(LD-3) → {@code
   * nickname_ai_review}(닉네임 검토).
   */
  private Applied apply(ValidatedChange change) {
    MemberStateRow member =
        memberRepository.lockStateByUid(change.uid()).orElseThrow(MemberException::notFound);
    if (MemberState.isSystem(member.getKind())) {
      // 시스템 계정은 회원이 아니다 — 지움 여부와 관계없이 「회원 없음」이고 바꾸지도 기록하지도 않는다(ARCH-FDH-336 LD-6).
      throw MemberException.notFound();
    }
    if (member.getDeletedAt() != null) {
      throw MemberException.withdrawn();
    }
    long userId = member.getId();
    UserProfile profile =
        userProfileRepository
            .findByUserIdForUpdate(userId)
            .orElseThrow(
                () ->
                    new IllegalStateException("활성 회원의 프로필 행이 없습니다 — userId=%d".formatted(userId)));
    if (!profile.getNickname().equals(change.expectedNickname())
        || profile.getNicknameCode() != change.expectedNicknameCode()) {
      throw MemberException.nicknameChanged();
    }

    long code =
        nicknameRules.issueCode(
            change.nickname(), userProfileRepository::existsByNicknameAndNicknameCode);
    Instant now = clock.instant();
    int updated =
        userProfileRepository.changeNickname(
            userId,
            change.expectedNickname(),
            change.expectedNicknameCode(),
            change.nickname(),
            code,
            now);
    if (updated != 1) {
      throw MemberException.nicknameChanged();
    }
    // 행이 없으면(판정 전에 저장된 닉네임·서버가 발급한 이름) 0행 — 그대로 둔다.
    nicknameAiReviewRepository.markReviewedByNicknameChange(
        profile.getId(), now, change.actorName());

    auditLogWriter.write(
        new RecordAuditCommand(
            change.actorName(),
            MemberAuditActions.ACTION_NICKNAME_CHANGE,
            MemberAuditActions.TARGET_TYPE,
            userId,
            change.uid().toString(),
            detail(change, code)));
    return new Applied(
        userId, new MemberNicknameChangeResult(change.nickname(), NicknameRules.format(code)));
  }

  /**
   * 변경 행 {@code detail} — 키 순서는 {@code nickname}·{@code nicknameCode}·{@code reason}, 코드는 0 채움
   * 6자리(§3.5).
   */
  private static Map<String, Object> detail(ValidatedChange change, long code) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("nickname", fromTo(change.expectedNickname(), change.nickname()));
    detail.put(
        "nicknameCode",
        fromTo(NicknameRules.format(change.expectedNicknameCode()), NicknameRules.format(code)));
    detail.put("reason", change.reason());
    return detail;
  }

  private static Map<String, Object> fromTo(String from, String to) {
    Map<String, Object> pair = new LinkedHashMap<>();
    pair.put("from", from);
    pair.put("to", to);
    return pair;
  }

  /** core 에 반영된 변경 — 마지막 틈의 로그가 {@code users.id}를 쓴다. */
  private record Applied(long userId, MemberNicknameChangeResult result) {}
}
