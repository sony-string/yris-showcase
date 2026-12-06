package com.yris.admin.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditLogWriter;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.crossdb.core.entity.UserProfile;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberStateRow;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.UserProfileRepository;
import com.yris.admin.member.dto.interdomain.result.MemberNicknameChangeResult;
import com.yris.admin.member.service.MemberRequestValidator.ValidatedChange;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 변경 경계의 순서와 코드 발급 — 겹침 재발급(케이스 42), 다섯 번 모두 겹침(43), core 커밋 뒤 admin 커밋 실패(56의 단위 판), 닉네임 판정 행 자동
 * 확인(닉네임 검토).
 *
 * <p>트랜잭션 매니저는 목이다. 여기서 보는 것은 «무엇을 어떤 순서로 부르는가»이고, 실제 커밋·롤백의 효과는 통합 테스트가 실 DB 위에서 본다.
 */
class MemberNicknameWriterTest {

  private static final Instant NOW = Instant.parse("2026-10-20T01:00:00Z");
  private static final UUID UID = UUID.fromString("01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07");
  private static final long USER_ID = 7L;
  private static final long PROFILE_ID = 70L;

  private final MemberRepository memberRepository = mock(MemberRepository.class);
  private final UserProfileRepository userProfileRepository = mock(UserProfileRepository.class);
  private final NicknameAiReviewRepository nicknameAiReviewRepository =
      mock(NicknameAiReviewRepository.class);
  private final AuditLogWriter auditLogWriter = mock(AuditLogWriter.class);
  private final PlatformTransactionManager adminTransactionManager =
      mock(PlatformTransactionManager.class);
  private final PlatformTransactionManager coreTransactionManager =
      mock(PlatformTransactionManager.class);
  private final NicknameRules nicknameRules = spy(new NicknameRules());
  private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

  private MemberNicknameWriter writer;

  @BeforeEach
  void setUp() {
    given(adminTransactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
    given(coreTransactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
    MemberStateRow state = mock(MemberStateRow.class);
    given(state.getId()).willReturn(USER_ID);
    given(memberRepository.lockStateByUid(UID)).willReturn(Optional.of(state));
    UserProfile profile = mock(UserProfile.class);
    given(profile.getId()).willReturn(PROFILE_ID);
    given(profile.getNickname()).willReturn("길동01012345678");
    given(profile.getNicknameCode()).willReturn(507311L);
    given(userProfileRepository.findByUserIdForUpdate(USER_ID)).willReturn(Optional.of(profile));
    given(
            userProfileRepository.changeNickname(
                anyLong(), anyString(), anyLong(), anyString(), anyLong(), any()))
        .willReturn(1);
    writer =
        new MemberNicknameWriter(
            memberRepository,
            userProfileRepository,
            nicknameAiReviewRepository,
            auditLogWriter,
            nicknameRules,
            meterRegistry,
            Clock.fixed(NOW, ZoneOffset.UTC),
            adminTransactionManager,
            coreTransactionManager);
  }

  @Test
  @DisplayName("케이스 42 — 첫 난수의 (아리스, 코드) 조합이 있으면 다른 코드로 갱신하고 겹침 확인은 2회다")
  void reissuesWhenCombinationIsTaken() {
    willReturn(111_111, 222_222).given(nicknameRules).drawCode();
    given(userProfileRepository.existsByNicknameAndNicknameCode("아리스", 111_111L)).willReturn(true);
    given(userProfileRepository.existsByNicknameAndNicknameCode("아리스", 222_222L)).willReturn(false);

    MemberNicknameChangeResult result = writer.change(change());

    assertThat(result.nicknameCode()).isEqualTo("222222");
    then(userProfileRepository)
        .should(times(2))
        .existsByNicknameAndNicknameCode(eq("아리스"), anyLong());
    then(userProfileRepository)
        .should()
        .changeNickname(USER_ID, "길동01012345678", 507_311L, "아리스", 222_222L, NOW);
  }

  @Test
  @DisplayName("케이스 43 — 다섯 난수가 모두 겹치면 500(IllegalStateException)이고 UPDATE·기록 INSERT 는 0회다")
  void failsAfterFiveCollisions() {
    given(userProfileRepository.existsByNicknameAndNicknameCode(eq("아리스"), anyLong()))
        .willReturn(true);

    assertThatThrownBy(() -> writer.change(change()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining("아리스");

    then(userProfileRepository)
        .should(times(5))
        .existsByNicknameAndNicknameCode(eq("아리스"), anyLong());
    then(userProfileRepository)
        .should(never())
        .changeNickname(anyLong(), anyString(), anyLong(), anyString(), anyLong(), any());
    then(nicknameAiReviewRepository)
        .should(never())
        .markReviewedByNicknameChange(anyLong(), any(), anyString());
    then(auditLogWriter).should(never()).write(any());
    then(coreTransactionManager).should(never()).commit(any());
    then(adminTransactionManager).should(never()).commit(any());
  }

  @Test
  @DisplayName(
      "순서 — admin 시작 → core 시작 → users 잠금 → 프로필 잠금 → UPDATE → 판정 행 확인됨 → 기록 → core 커밋 → admin 커밋")
  void followsBoundaryOrder() {
    willReturn(52_781).given(nicknameRules).drawCode();

    MemberNicknameChangeResult result = writer.change(change());

    assertThat(result.nicknameCode()).isEqualTo("052781");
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
    order
        .verify(userProfileRepository)
        .changeNickname(anyLong(), anyString(), anyLong(), anyString(), anyLong(), any());
    order
        .verify(nicknameAiReviewRepository)
        .markReviewedByNicknameChange(PROFILE_ID, NOW, "admin-example");
    order.verify(auditLogWriter).write(any());
    order.verify(coreTransactionManager).commit(any());
    order.verify(adminTransactionManager).commit(any());

    ArgumentCaptor<RecordAuditCommand> written = ArgumentCaptor.forClass(RecordAuditCommand.class);
    then(auditLogWriter).should().write(written.capture());
    assertThat(written.getValue().detail())
        .containsExactly(
            Map.entry("nickname", Map.of("from", "길동01012345678", "to", "아리스")),
            Map.entry("nicknameCode", Map.of("from", "507311", "to", "052781")),
            Map.entry("reason", "전화번호 포함"));
    assertThat(written.getValue().targetLabel()).isEqualTo(UID.toString());
  }

  @Test
  @DisplayName("core 커밋 뒤 admin 커밋이 실패하면 성공으로 답하고 카운터를 1 올린다")
  void answersSuccessWhenOnlyAdminCommitFails() {
    willReturn(52_781).given(nicknameRules).drawCode();
    willThrow(new TransactionSystemException("admin commit failed"))
        .given(adminTransactionManager)
        .commit(any(TransactionStatus.class));

    MemberNicknameChangeResult result = writer.change(change());

    assertThat(result.nicknameCode()).isEqualTo("052781");
    assertThat(
            meterRegistry
                .counter(AuditRecorder.FAILURE_METER, "target_type", MemberAuditActions.TARGET_TYPE)
                .count())
        .isEqualTo(1.0);
  }

  @Test
  @DisplayName("core 커밋 전 실패는 그대로 나가고 카운터를 올리지 않는다")
  void rethrowsWhenCoreCommitFails() {
    willReturn(52_781).given(nicknameRules).drawCode();
    willThrow(new TransactionSystemException("core commit failed"))
        .given(coreTransactionManager)
        .commit(any(TransactionStatus.class));

    assertThatThrownBy(() -> writer.change(change()))
        .isInstanceOf(TransactionSystemException.class);
    assertThat(meterRegistry.find(AuditRecorder.FAILURE_METER).counter()).isNull();
  }

  @Test
  @DisplayName("판정 행 자동 확인이 DB 오류로 실패하면 기록 없이 예외가 나가고 두 트랜잭션 모두 커밋하지 않는다(닉네임 검토)")
  void rethrowsWhenAutoConfirmFails() {
    willReturn(52_781).given(nicknameRules).drawCode();
    willThrow(new DataAccessResourceFailureException("nickname_ai_review unavailable"))
        .given(nicknameAiReviewRepository)
        .markReviewedByNicknameChange(anyLong(), any(), anyString());

    assertThatThrownBy(() -> writer.change(change()))
        .isInstanceOf(DataAccessResourceFailureException.class);

    then(auditLogWriter).should(never()).write(any());
    then(coreTransactionManager).should(never()).commit(any());
    then(adminTransactionManager).should(never()).commit(any());
    assertThat(meterRegistry.find(AuditRecorder.FAILURE_METER).counter()).isNull();
  }

  private static ValidatedChange change() {
    return new ValidatedChange(UID, "아리스", "전화번호 포함", "길동01012345678", 507_311L, "admin-example");
  }
}
