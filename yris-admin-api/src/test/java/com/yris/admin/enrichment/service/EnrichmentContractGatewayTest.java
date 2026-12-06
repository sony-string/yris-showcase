package com.yris.admin.enrichment.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.EnrichmentQueueViewRepository;
import com.yris.admin.enrichment.exception.EnrichmentException;
import com.yris.admin.enrichment.service.EnrichmentContractGateway.Criteria;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 창구의 두 약속 — <strong>실패를 갈래로 옮기는 규칙</strong>과 <strong>판정 명령을 한 번만 읽는 규율</strong>.
 *
 * <p>거부 쪽은 통합 테스트가 실제 계약 함수 위에서도 본다. 여기서만 볼 수 있는 것은 장애 쪽이다 — SQLState가 없는 실패를 실제 DB로 만들려면 연결을 끊어야
 * 하고, 그 조작은 컨테이너를 공유하는 다른 테스트까지 함께 무너뜨린다.
 *
 * <p>조회 횟수도 여기서만 고정된다. 목록 응답만 보면 행마다 조회하는 구현과 한 번 읽는 구현이 <strong>같은 답</strong>을 내므로, 쪽 하나가 조회 수십 번이
 * 되는 회귀가 통합 테스트에서는 초록으로 지나간다.
 */
class EnrichmentContractGatewayTest {

  /** plpgsql {@code RAISE EXCEPTION} — 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  private static final UUID CANDIDATE_ID = UUID.fromString("11111111-2222-4333-8444-555555555555");

  /** 케이스 35 — 계약이 형태 검증 사유로 거부하면 재시도가 영영 실패한다. */
  @Test
  @DisplayName("적재 중 SQLState P0001은 contract-rejected로 옮긴다")
  void mapsRaiseExceptionToContractRejected() {
    EnrichmentContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException(
                    "enrich_promote target_key {candidate_id} 필수", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(
            () -> gateway.enqueueDecision(CANDIDATE_ID, Decision.PROMOTE, null, "admin-example"))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_REJECTED);
  }

  /** 케이스 36 — 연결·타임아웃에는 SQLState가 없다. 그 없음이 곧 「지금 안 된다」의 표지다. */
  @Test
  @DisplayName("적재 중 SQLState 없는 실패는 upstream-unavailable로 옮긴다")
  void mapsEnqueueFailureToUpstreamUnavailable() {
    EnrichmentContractGateway gateway =
        gatewayThrowing(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(
            () -> gateway.enqueueDecision(CANDIDATE_ID, Decision.REJECT, "사유", "admin-example"))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 케이스 36 — 회수 경로도 같은 갈래로 닫힌다. */
  @Test
  @DisplayName("회수 중 SQLState 없는 실패는 upstream-unavailable로 옮긴다")
  void mapsCancelFailureToUpstreamUnavailable() {
    EnrichmentContractGateway gateway =
        gatewayThrowing(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(() -> gateway.cancelDecision(CANDIDATE_ID, null, "admin-example"))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** P0001이 아닌 SQLState는 계약의 판정이 아니다 — 「규칙이 갈렸다」로 읽으면 화면이 잘못된 안내를 낸다. */
  @Test
  @DisplayName("P0001이 아닌 SQLState도 upstream-unavailable로 옮긴다")
  void mapsOtherSqlStatesToUpstreamUnavailable() {
    EnrichmentContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call", "SELECT 1", new SQLException("syntax error", "42601")));

    assertThatThrownBy(
            () -> gateway.enqueueDecision(CANDIDATE_ID, Decision.PROMOTE, null, "admin-example"))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 취소와 소화의 경합 — 규칙 갈림이 아니라 늦음이라 별도 갈래로 옮긴다. */
  @Test
  @DisplayName("회수 중 «이미 소화된 명령» 거부는 command-consumed로 옮긴다")
  void mapsConsumedRejectionToCommandConsumed() {
    EnrichmentContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException(
                    "ERROR: 이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): x",
                    RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.cancelDecision(CANDIDATE_ID, null, "admin-example"))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.COMMAND_CONSUMED);
  }

  /** 문면 대조는 경합 폴백 전용이다 — 다른 거부 문면은 그대로 계약 거부로 남는다. */
  @Test
  @DisplayName("회수 중 다른 계약 거부는 contract-rejected로 옮긴다")
  void mapsOtherCancelRejectionToContractRejected() {
    EnrichmentContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException("행위자 이름은 필수다(취소자 감사)", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.cancelDecision(CANDIDATE_ID, null, "admin-example"))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_REJECTED);
  }

  /** 케이스 13 — 조회 실패는 빈 큐(200·0건)와 상태코드로 갈려야 한다. */
  @Test
  @DisplayName("목록 조회의 계약 장애는 upstream-unavailable로 옮긴다")
  void mapsQueryFailureToUpstreamUnavailable() {
    Fixture fixture = new Fixture();
    given(
            fixture.candidates.findCandidatePage(
                anyLong(), any(), any(), any(), any(), any(Pageable.class)))
        .willThrow(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(() -> fixture.gateway.readCandidatePage(unfiltered(), 1, 20))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /**
   * 케이스 13 — 트랜잭션을 여는 자리의 실패도 같은 갈래다.
   *
   * <p>애노테이션으로 경계를 열면 이 실패가 프록시에서 나 메서드 안의 {@code catch}에 닿지 않는다. 그때 응답은 5xx가 되고 화면은 빈 큐와 조회 실패를 가릴
   * 수 없다.
   */
  @Test
  @DisplayName("트랜잭션을 열지 못하는 실패도 upstream-unavailable로 옮긴다")
  void mapsTransactionFailureToUpstreamUnavailable() {
    Fixture fixture = new Fixture();
    given(fixture.transactionManager.getTransaction(any()))
        .willThrow(new CannotCreateTransactionException("no connection"));

    assertThatThrownBy(() -> fixture.gateway.readCandidatePage(unfiltered(), 1, 20))
        .isInstanceOf(EnrichmentException.class)
        .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 케이스 11 — 후보가 몇 건이든 판정 명령 조회는 한 번이다. */
  @Test
  @DisplayName("후보 한 쪽을 읽을 때 판정 명령 조회는 한 번뿐이다")
  void readsDecisionCommandsOnce() {
    Fixture fixture = new Fixture();

    assertThatCode(() -> fixture.gateway.readCandidatePage(unfiltered(), 1, 20))
        .doesNotThrowAnyException();

    then(fixture.activities)
        .should(times(1))
        .findEnrichmentDecisions(eq(21L), isNull(), eq("open"));
  }

  private static Criteria unfiltered() {
    return new Criteria(21L, null, null, null, null);
  }

  /** 저장소 목이 빈 답을 내는 기본 배선 — 실패를 심는 테스트가 그 위에 스텁을 얹는다. */
  private static final class Fixture {

    private final EnrichmentQueueViewRepository candidates =
        mock(EnrichmentQueueViewRepository.class);
    private final AdminActivityViewRepository activities = mock(AdminActivityViewRepository.class);
    private final PlatformTransactionManager transactionManager =
        mock(PlatformTransactionManager.class);
    private final EnrichmentContractGateway gateway;

    private Fixture() {
      given(transactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
      given(
              candidates.findCandidatePage(
                  anyLong(), any(), any(), any(), any(), any(Pageable.class)))
          .willReturn(Page.empty());
      given(activities.findEnrichmentDecisions(anyLong(), any(), any())).willReturn(List.of());
      gateway =
          new EnrichmentContractGateway(
              mock(JdbcClient.class),
              candidates,
              activities,
              new ObjectMapper(),
              transactionManager);
    }
  }

  /** 깊은 스텁으로 유창한 호출 사슬을 세운다 — 이 테스트가 보는 것은 SQL이 아니라 던져진 예외의 갈래다. */
  private static EnrichmentContractGateway gatewayThrowing(RuntimeException failure) {
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(String.class).single())
        .willThrow(failure);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(Boolean.class).single())
        .willThrow(failure);
    return new EnrichmentContractGateway(
        jdbcClient,
        mock(EnrichmentQueueViewRepository.class),
        mock(AdminActivityViewRepository.class),
        new ObjectMapper(),
        mock(PlatformTransactionManager.class));
  }
}
