package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.audit.service.AuditRecorder;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;

/**
 * 두 DB 쓰기 순서가 실패에서 어떻게 남는가(LD-6 · LD-8, 케이스 19·20·54·55·56·73).
 *
 * <p>admin DB 순단을 실물로 낼 수단이 없어 스파이 한 자리를 실패시킨다({@code CurationAuditFailureIT} 선례). 스파이는 공용 바탕에 있어
 * 컨텍스트를 늘리지 않고, 매 테스트 뒤 실물로 돌아간다.
 */
@ExtendWith(OutputCaptureExtension.class)
class MemberFailureIT extends MemberIntegrationTest {

  @Test
  @DisplayName("케이스 19 — 열람 기록 INSERT 가 실패하면 503, 상세 칸 없음·기록 0행·프로필·이메일 조회 0회")
  void hidesDetailWhenViewRecordFails() {
    Member member = memberA();
    willThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .given(adminAuditLogRepository)
        .save(any());

    Reply reply = detail(member.uidText());

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(reply.raw()).doesNotContain("email").doesNotContain(A_NICKNAME);
    assertThat(auditTotal()).isZero();
    then(userProfileRepository).should(never()).findAllByUserId(anyLong());
    then(memberRepository).should(never()).findCurrentEmails(anyLong());
  }

  @Test
  @DisplayName("케이스 20 — 기록 커밋 뒤 상세 읽기가 실패하면 503, 열람 행 1개는 남는다")
  void keepsViewRowWhenDetailReadFails() {
    Member member = memberA();
    willThrow(new DataAccessResourceFailureException("core DB 순단"))
        .given(userProfileRepository)
        .findAllByUserId(anyLong());

    Reply reply = detail(member.uidText());

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(auditCount("users.view")).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 54 — 변경 기록 INSERT 가 실패하면 503, core 도 롤백돼 바뀜 없음")
  void rollsBackCoreWhenChangeRecordFails() {
    Member a = memberA();
    Map<String, Object> before = profileRow(a);
    willThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .given(adminAuditLogRepository)
        .save(any());

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertUnchanged(a, before);
  }

  @Test
  @DisplayName("케이스 55 — core UPDATE 가 실패하면 503, 기록 0행·바뀜 없음")
  void writesNothingWhenCoreUpdateFails() {
    Member a = memberA();
    Map<String, Object> before = profileRow(a);
    willThrow(new DataAccessResourceFailureException("core DB 순단"))
        .given(userProfileRepository)
        .changeNickname(anyLong(), anyString(), anyLong(), anyString(), anyLong(), any());

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(auditTotal()).isZero();
    assertUnchanged(a, before);
  }

  @Test
  @DisplayName(
      "케이스 56 — core 커밋 뒤 admin 커밋이 실패하면 200 · 아리스로 바뀜 · 변경 행 0 · 카운터 1 · 로그에 닉네임·사유·uid 없음")
  void answersSuccessWhenOnlyAdminCommitFails(CapturedOutput output) {
    Member a = memberA();
    double countBefore = counter(AuditRecorder.FAILURE_METER, "target_type", "users");
    AtomicBoolean coreCommitted = new AtomicBoolean(false);
    // core 커밋이 끝난 뒤에만 admin 커밋을 실패시킨다. 실패는 실제로 롤백한 뒤 던져 연결·동기화를 정리한다.
    willAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              if (((TransactionStatus) invocation.getArgument(0)).isNewTransaction()) {
                coreCommitted.set(true);
              }
              return result;
            })
        .given(coreTransactionManager)
        .commit(any());
    willAnswer(
            invocation -> {
              TransactionStatus status = invocation.getArgument(0);
              if (coreCommitted.get() && status.isNewTransaction()) {
                adminTransactionManager.rollback(status);
                throw new TransactionSystemException("admin commit failed");
              }
              return invocation.callRealMethod();
            })
        .given(adminTransactionManager)
        .commit(any());

    Reply reply = change(a.uidText(), bodyB("아리스", "전화번호 포함"));

    assertThat(reply.status()).isEqualTo(200);
    assertThat(reply.json().path("nickname").asString()).isEqualTo("아리스");
    assertThat(profileRow(a).get("nickname")).isEqualTo("아리스");
    assertThat(auditCount("users.nickname_change")).isZero();
    assertThat(counter(AuditRecorder.FAILURE_METER, "target_type", "users") - countBefore)
        .isEqualTo(1.0);
    assertThat(output.getAll())
        .contains("users.nickname_change")
        .contains("TransactionSystemException")
        .doesNotContain("아리스")
        .doesNotContain("전화번호 포함")
        .doesNotContain(a.uidText());
  }

  @Test
  @DisplayName("케이스 73 — 겹침 확인 뒤 같은 (닉네임, 코드)가 먼저 커밋되면 UNIQUE 위반으로 503, 기록 0행·바뀜 없음")
  void answersUnavailableWhenNicknameCodeRaceHitsUnique(CapturedOutput output) {
    Member a = memberA();
    Map<String, Object> before = profileRow(a);
    willReturn(424_242).given(nicknameRules).drawCode();
    // 겹침 확인이 빈 자리를 본 직후 다른 회원이 같은 조합을 저장해 커밋한 상황. 요청 스레드의 core 트랜잭션과
    // 다른 연결이어야 하므로 별도 스레드에서 넣는다. 확인 자체는 그 시점의 실제 답(없음)을 돌려준다.
    willAnswer(
            invocation -> {
              CompletableFuture.runAsync(
                      () -> insertMember(MemberSpec.of("아리스", 424_242L, NOW.minusSeconds(3_600))))
                  .join();
              return false;
            })
        .given(userProfileRepository)
        .existsByNicknameAndNicknameCode(anyString(), anyLong());

    Reply reply = change(a.uidText(), bodyB());

    assertThat(reply.status()).isEqualTo(503);
    assertThat(reply.type()).isEqualTo("upstream-unavailable");
    assertThat(reply.raw()).doesNotContain("아리스").doesNotContain("424242");
    // core 커밋 전 실패라 admin 트랜잭션도 되돌아간다 — 변경 행은 INSERT 조차 되지 않는다.
    assertThat(auditTotal()).isZero();
    then(adminAuditLogRepository).should(never()).save(any());
    assertUnchanged(a, before);
    assertThat(
            coreDb
                .sql(
                    "SELECT count(*) FROM user_profiles WHERE nickname = '아리스' AND nickname_code = 424242")
                .query(Long.class)
                .single())
        .isEqualTo(1L);
    assertThat(output.getAll()).contains("DataIntegrityViolationException");
  }
}
