package com.yris.admin.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.crossdb.core.entity.NicknameAiReview;
import com.yris.admin.crossdb.core.entity.NicknameReviewStatus;
import com.yris.admin.crossdb.core.entity.NicknameReviewVia;
import com.yris.admin.crossdb.core.entity.UserProfile;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberStateRow;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository.NicknameReviewRow;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult;
import com.yris.admin.member.service.NicknameReviewRequestValidator.ValidatedConfirm;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 「문제없음 확인」 경계의 순서와 갈래 — 잠금 순서, 404·409·멱등, core 커밋 뒤 admin 커밋 실패.
 *
 * <p>트랜잭션 매니저는 목이다. 여기서 보는 것은 «무엇을 어떤 순서로 부르는가»이고, 실제 잠금·커밋의 효과는 통합 테스트({@code
 * NicknameReviewConfirmIT})가 실 DB 위에서 본다.
 */
class NicknameReviewWriterTest {

  private static final Instant NOW = Instant.parse("2026-10-20T01:00:00Z");
  private static final Instant JUDGED_AT = Instant.parse("2026-10-19T08:30:00Z");
  private static final UUID UID = UUID.fromString("01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07");
  private static final long USER_ID = 7L;
  private static final long PROFILE_ID = 70L;
  private static final String JUDGED = "아리스";

  private final MemberRepository memberRepository = mock(MemberRepository.class);
  private final UserProfileRepository userProfileRepository = mock(UserProfileRepository.class);
  private final NicknameAiReviewRepository nicknameAiReviewRepository =
      mock(NicknameAiReviewRepository.class);
  private final AuditLogWriter auditLogWriter = mock(AuditLogWriter.class);
  private final PlatformTransactionManager adminTransactionManager =
      mock(PlatformTransactionManager.class);
  private final PlatformTransactionManager coreTransactionManager =
      mock(PlatformTransactionManager.class);
  private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
  private final MemberStateRow state = mock(MemberStateRow.class);
  private final NicknameAiReview review = mock(NicknameAiReview.class);

  private NicknameReviewWriter writer;

  @BeforeEach
  void setUp() {
    given(adminTransactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
    given(coreTransactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
    given(state.getId()).willReturn(USER_ID);
    given(memberRepository.lockStateByUid(UID)).willReturn(Optional.of(state));
    UserProfile profile = mock(UserProfile.class);
    given(profile.getId()).willReturn(PROFILE_ID);
    given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(profile));
    given(review.getNickname()).willReturn(JUDGED);
    given(review.getJudgedAt()).willReturn(JUDGED_AT);
    given(review.getInappropriate()).willReturn(new BigDecimal("0.4900"));
    given(review.getPolitical()).willReturn(new BigDecimal("0.0000"));
    given(review.getImpersonation()).willReturn(new BigDecimal("0.0200"));
    given(review.getInappropriateThreshold()).willReturn(new BigDecimal("0.650"));
    given(review.getPoliticalThreshold()).willReturn(new BigDecimal("0.300"));
    given(review.getImpersonationThreshold()).willReturn(new BigDecimal("0.800"));
    given(nicknameAiReviewRepository.findByUserProfileIdForUpdate(PROFILE_ID))
        .willReturn(Optional.of(review));
    given(nicknameAiReviewRepository.confirm(PROFILE_ID, JUDGED, NOW, "admin-example")).willReturn(1);
    writer =
        new NicknameReviewWriter(
            memberRepository,
            userProfileRepository,
            nicknameAiReviewRepository,
            auditLogWriter,
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC),
            adminTransactionManager,
            coreTransactionManager);
  }

  @Test
  @DisplayName(
      "순서 — admin 시작 → core 시작 → users 잠금 → 프로필 잠금 → 판정 행 잠금 → 확인 UPDATE → 기록 → 다시 읽기 → core 커밋 → admin 커밋")
  void followsBoundaryOrder() {
    stubRow(NicknameReviewStatus.REVIEWED, NicknameReviewVia.CONFIRM);

    NicknameReviewRowResult result = writer.confirm(confirm(JUDGED));

    assertThat(result.status()).isEqualTo("REVIEWED");
    assertThat(result.reviewedVia()).isEqualTo("CONFIRM");
    InOrder order =
        inOrder(
            adminTransactionManager,
            coreTransactionManager,
            memberRepository,
            userProfileRepository,
            nicknameAiReviewRepository,
            auditLogWriter);
    order.verify(adminTransactionManager).getTransaction(any());
    order.verify(coreTransactionManager).getTransaction(any());
    order.verify(memberRepository).lockStateByUid(UID);
    order.verify(userProfileRepository).findByUserIdForUpdate(USER_ID);
    order.verify(nicknameAiReviewRepository).findByUserProfileIdForUpdate(PROFILE_ID);
    order.verify(nicknameAiReviewRepository).confirm(PROFILE_ID, JUDGED, NOW, "admin-example");
    order.verify(auditLogWriter).write(any());
    order.verify(nicknameAiReviewRepository).findRow(PROFILE_ID);
    order.verify(coreTransactionManager).commit(any());
    order.verify(adminTransactionManager).commit(any());
  }

  @Test
  @DisplayName(
      "확인 기록 1줄 — users.nickname_review_confirm · users · users.id · uid · detail 은 확인한 판정")
  void recordsConfirmRow() {
    stubRow(NicknameReviewStatus.REVIEWED, NicknameReviewVia.CONFIRM);

    writer.confirm(confirm(JUDGED));

    ArgumentCaptor<RecordAuditCommand> written = ArgumentCaptor.forClass(RecordAuditCommand.class);
    then(auditLogWriter).should().write(written.capture());
    RecordAuditCommand command = written.getValue();
    assertThat(command.actorName()).isEqualTo("admin-example");
    assertThat(command.action()).isEqualTo("users.nickname_review_confirm");
    assertThat(command.targetType()).isEqualTo("users");
    assertThat(command.targetId()).isEqualTo(USER_ID);
    assertThat(command.targetLabel()).isEqualTo(UID.toString());
    assertThat(command.detail())
        .containsExactly(
            Map.entry("judgedNickname", JUDGED),
            Map.entry("judgedAt", "2026-10-19T08:30:00Z"),
            Map.entry("inappropriate", new BigDecimal("0.4900")),
            Map.entry("political", new BigDecimal("0.0000")),
            Map.entry("impersonation", new BigDecimal("0.0200")),
            Map.entry("thresholds", thresholds()));
    @SuppressWarnings("unchecked")
    Map<String, Object> thresholds = (Map<String, Object>) command.detail().get("thresholds");
    assertThat(thresholds.keySet())
        .as("기준값 칸 순서는 부적절 → 정치 → 사칭")
        .containsExactly("inappropriate", "political", "impersonation");
  }

  @Test
  @DisplayName("멱등 — 이미 확인됨이고 같은 점수 닉네임이면 UPDATE·기록 없이 그 행을 돌려준다")
  void returnsReviewedRowAsIs() {
    given(review.isReviewed()).willReturn(true);
    stubRow(NicknameReviewStatus.REVIEWED, NicknameReviewVia.NICKNAME_CHANGE);

    NicknameReviewRowResult result = writer.confirm(confirm(JUDGED));

    assertThat(result.reviewedVia()).isEqualTo("NICKNAME_CHANGE");
    assertThat(result.reviewedBy()).isEqualTo("admin-example2");
    then(nicknameAiReviewRepository)
        .should(never())
        .confirm(anyLong(), anyString(), any(), anyString());
    then(auditLogWriter).should(never()).write(any());
    then(coreTransactionManager).should().commit(any());
  }

  @Test
  @DisplayName("409 — 점수 닉네임이 화면이 본 값과 다르면 nickname-review-stale, 이미 확인됨이어도 같다")
  void rejectsStaleNickname() {
    given(review.isReviewed()).willReturn(true);

    assertErrorCode(() -> writer.confirm(confirm("메오")), ErrorCode.NICKNAME_REVIEW_STALE);

    assertNothingWritten();
  }

  @Test
  @DisplayName("404 — 회원이 없으면 nickname-review-not-found, 프로필·판정 행은 잠그지 않는다")
  void rejectsMissingMember() {
    given(memberRepository.lockStateByUid(UID)).willReturn(Optional.empty());

    assertErrorCode(() -> writer.confirm(confirm(JUDGED)), ErrorCode.NICKNAME_REVIEW_NOT_FOUND);

    then(userProfileRepository).should(never()).findByUserIdForUpdate(anyLong());
    then(nicknameAiReviewRepository).should(never()).findByUserProfileIdForUpdate(anyLong());
    assertNothingWritten();
  }

  @Test
  @DisplayName("404 — 탈퇴한 회원이면 nickname-review-not-found(없음과 가르지 않는다)")
  void rejectsWithdrawnMember() {
    given(state.getDeletedAt()).willReturn(NOW.minusSeconds(60));

    assertErrorCode(() -> writer.confirm(confirm(JUDGED)), ErrorCode.NICKNAME_REVIEW_NOT_FOUND);

    then(nicknameAiReviewRepository).should(never()).findByUserProfileIdForUpdate(anyLong());
    assertNothingWritten();
  }

  @Test
  @DisplayName("404 — 판정 행이 없으면 nickname-review-not-found")
  void rejectsMissingReview() {
    given(nicknameAiReviewRepository.findByUserProfileIdForUpdate(PROFILE_ID))
        .willReturn(Optional.empty());

    assertErrorCode(() -> writer.confirm(confirm(JUDGED)), ErrorCode.NICKNAME_REVIEW_NOT_FOUND);

    assertNothingWritten();
  }

  @Test
  @DisplayName("잠근 행을 UPDATE 가 못 바꾸면(0행) 500 으로 드러내고 기록하지 않는다")
  void failsWhenLockedRowIsNotUpdated() {
    given(nicknameAiReviewRepository.confirm(PROFILE_ID, JUDGED, NOW, "admin-example")).willReturn(0);

    assertThatThrownBy(() -> writer.confirm(confirm(JUDGED)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(JUDGED);

    then(auditLogWriter).should(never()).write(any());
    then(coreTransactionManager).should(never()).commit(any());
  }

  @Test
  @DisplayName("core 커밋 뒤 admin 커밋이 실패하면 성공으로 답하고 카운터를 1 올린다")
  void answersSuccessWhenOnlyAdminCommitFails() {
    stubRow(NicknameReviewStatus.REVIEWED, NicknameReviewVia.CONFIRM);
    willThrow(new TransactionSystemException("admin commit failed"))
        .given(adminTransactionManager)
        .commit(any(TransactionStatus.class));

    NicknameReviewRowResult result = writer.confirm(confirm(JUDGED));

    assertThat(result.status()).isEqualTo("REVIEWED");
    assertThat(
            meterRegistry
                .counter(AuditRecorder.FAILURE_METER, "target_type", MemberAuditActions.TARGET_TYPE)
                .count())
        .isEqualTo(1.0);
  }

  @Test
  @DisplayName("멱등 응답에서 admin 커밋이 실패해도 잃은 기록이 없으니 카운터를 올리지 않는다")
  void doesNotCountIdempotentAdminCommitFailure() {
    given(review.isReviewed()).willReturn(true);
    stubRow(NicknameReviewStatus.REVIEWED, NicknameReviewVia.CONFIRM);
    willThrow(new TransactionSystemException("admin commit failed"))
        .given(adminTransactionManager)
        .commit(any(TransactionStatus.class));

    assertThat(writer.confirm(confirm(JUDGED)).status()).isEqualTo("REVIEWED");
    assertThat(meterRegistry.find(AuditRecorder.FAILURE_METER).counter()).isNull();
  }

  @Test
  @DisplayName("core 커밋 전 실패는 그대로 나가고 카운터를 올리지 않는다")
  void rethrowsWhenCoreCommitFails() {
    stubRow(NicknameReviewStatus.REVIEWED, NicknameReviewVia.CONFIRM);
    willThrow(new TransactionSystemException("core commit failed"))
        .given(coreTransactionManager)
        .commit(any(TransactionStatus.class));

    assertThatThrownBy(() -> writer.confirm(confirm(JUDGED)))
        .isInstanceOf(TransactionSystemException.class);
    assertThat(meterRegistry.find(AuditRecorder.FAILURE_METER).counter()).isNull();
  }

  private void assertNothingWritten() {
    then(nicknameAiReviewRepository)
        .should(never())
        .confirm(anyLong(), anyString(), any(), anyString());
    then(auditLogWriter).should(never()).write(any());
    then(coreTransactionManager).should(never()).commit(any());
    then(adminTransactionManager).should(never()).commit(any());
  }

  private static void assertErrorCode(Runnable call, ErrorCode expected) {
    assertThatThrownBy(call::run)
        .isInstanceOf(YrisException.class)
        .extracting(e -> ((YrisException) e).getErrorCode())
        .isEqualTo(expected);
  }

  /** 확인 기록 {@code detail.thresholds} — 판정 행의 기준값 세 칸 그대로. */
  private static Map<String, Object> thresholds() {
    return Map.of(
        "inappropriate", new BigDecimal("0.650"),
        "political", new BigDecimal("0.300"),
        "impersonation", new BigDecimal("0.800"));
  }

  private static ValidatedConfirm confirm(String judgedNickname) {
    return new ValidatedConfirm(UID, judgedNickname, "admin-example");
  }

  /** 다시 읽기의 결과 — 목을 만든 뒤에 {@code findRow}에 건다(스터빙 안에서 스터빙하지 않는다). */
  private void stubRow(NicknameReviewStatus status, NicknameReviewVia via) {
    NicknameReviewRow row = row(status, via);
    given(nicknameAiReviewRepository.findRow(PROFILE_ID)).willReturn(Optional.of(row));
  }

  private static NicknameReviewRow row(NicknameReviewStatus status, NicknameReviewVia via) {
    NicknameReviewRow row = mock(NicknameReviewRow.class);
    given(row.getUid()).willReturn(UID);
    given(row.getNickname()).willReturn(JUDGED);
    given(row.getNicknameCode()).willReturn(123L);
    given(row.getJudgedNickname()).willReturn(JUDGED);
    given(row.getInappropriate()).willReturn(new BigDecimal("0.4900"));
    given(row.getPolitical()).willReturn(new BigDecimal("0.0000"));
    given(row.getImpersonation()).willReturn(new BigDecimal("0.0200"));
    given(row.getMaxScore()).willReturn(new BigDecimal("0.4900"));
    given(row.getInappropriateThreshold()).willReturn(new BigDecimal("0.650"));
    given(row.getPoliticalThreshold()).willReturn(new BigDecimal("0.300"));
    given(row.getImpersonationThreshold()).willReturn(new BigDecimal("0.800"));
    given(row.getJudgedAt()).willReturn(JUDGED_AT);
    given(row.getStatus()).willReturn(status);
    given(row.getReviewedAt()).willReturn(NOW);
    given(row.getReviewedBy())
        .willReturn(via == NicknameReviewVia.NICKNAME_CHANGE ? "admin-example2" : "admin-example");
    given(row.getReviewedVia()).willReturn(via);
    return row;
  }
}
