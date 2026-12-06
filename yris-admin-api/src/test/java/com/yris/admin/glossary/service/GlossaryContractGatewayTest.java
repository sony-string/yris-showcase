package com.yris.admin.glossary.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.GlossaryManualTermViewRepository;
import com.yris.admin.crossdb.guidegen.repository.GlossaryViewRepository;
import com.yris.admin.glossary.exception.GlossaryException;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 호출 실패가 <strong>두 갈래로 갈리는가</strong>.
 *
 * <p>실패의 종류가 응답의 종류를 정한다 — 규칙이 갈린 실패는 재시도가 영영 실패하고 장애는 재시도가 곧 복구다. 둘을 한 덩어리로 두면 어드민이 원인을 모른 채 무한
 * 재시도한다.
 *
 * <p>거부 쪽은 통합 테스트가 <strong>실제 계약 함수</strong> 위에서도 본다. 여기서만 볼 수 있는 것은 장애 쪽이다 — SQLState가 없는 실패를 실제
 * DB로 만들려면 연결을 끊어야 하고, 그 조작은 컨테이너를 공유하는 다른 테스트까지 함께 무너뜨린다.
 */
class GlossaryContractGatewayTest {

  /** plpgsql {@code RAISE EXCEPTION} — 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  @Test
  @DisplayName("SQLState P0001은 contract-rejected로 옮긴다")
  void mapsRaiseExceptionToContractRejected() {
    GlossaryContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call", "SELECT 1", new SQLException("철회 대상 등재가 없다", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.withdrawEntry(21L, "21:term:marines", "사유", "김민우"))
        .isInstanceOf(GlossaryException.class)
        .extracting(exception -> ((GlossaryException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_REJECTED);
  }

  /** 연결·타임아웃에는 SQLState가 없다 — 그 없음이 곧 「지금 안 된다」의 표지다. */
  @Test
  @DisplayName("SQLState가 없는 실패는 upstream-unavailable로 옮긴다")
  void mapsConnectionFailureToUpstreamUnavailable() {
    GlossaryContractGateway gateway =
        gatewayThrowing(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(() -> gateway.registerManualTerm(21L, "Grand Line", "위대한 항로", "김민우"))
        .isInstanceOf(GlossaryException.class)
        .extracting(exception -> ((GlossaryException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 다른 SQLState는 계약의 판정이 아니다 — 제약 위반·구문 오류를 「규칙이 갈렸다」로 읽으면 화면이 잘못된 안내를 낸다. */
  @Test
  @DisplayName("P0001이 아닌 SQLState도 upstream-unavailable로 옮긴다")
  void mapsOtherSqlStatesToUpstreamUnavailable() {
    GlossaryContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call", "SELECT 1", new SQLException("syntax error", "42601")));

    assertThatThrownBy(() -> gateway.cancelCorrection(UUID.randomUUID(), "김민우"))
        .isInstanceOf(GlossaryException.class)
        .extracting(exception -> ((GlossaryException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 실패 문면이 응답의 진단 값으로 실려야 어드민이 무엇이 갈렸는지 알 수 있다. */
  @Test
  @DisplayName("계약이 준 문면을 detail로 나른다")
  void carriesContractMessageAsDetail() {
    GlossaryContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call", "SELECT 1", new SQLException("철회 대상 등재가 없다", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.withdrawManualTerm(21L, "Grand Line", null, "김민우"))
        .hasMessageContaining("철회 대상 등재가 없다");
  }

  /** 깊은 스텁으로 유창한 호출 사슬을 세운다 — 이 테스트가 보는 것은 SQL이 아니라 던져진 예외의 갈래다. */
  private static GlossaryContractGateway gatewayThrowing(RuntimeException failure) {
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(String.class).single())
        .willThrow(failure);
    return new GlossaryContractGateway(
        jdbcClient,
        mock(GlossaryViewRepository.class),
        mock(GlossaryManualTermViewRepository.class),
        mock(AdminActivityViewRepository.class),
        new ObjectMapper());
  }
}
