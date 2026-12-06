package com.yris.admin.song.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SongLinkViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SongReviewQueueViewRepository;
import com.yris.admin.song.exception.SongException;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 호출 실패가 <strong>세 갈래로 갈리는가</strong>(SPEC-FDH-141-api 케이스 24 — ARCH §6 LD-4).
 *
 * <p>실패의 종류가 응답의 종류를 정한다 — 규칙이 갈린 실패는 재시도가 영영 실패하고 장애는 재시도가 곧 복구다. 회수 경로만 «이미 소화된 명령» 거부를 경합 폴백으로
 * 따로 뺀다(케이스 23의 갈래).
 *
 * <p>거부 쪽은 통합 테스트가 <strong>실제 계약 함수</strong> 위에서도 본다. 여기서만 볼 수 있는 것은 장애 쪽이다 — SQLState가 없는 실패를 실제
 * DB로 만들려면 연결을 끊어야 하고, 그 조작은 컨테이너를 공유하는 다른 테스트까지 함께 무너뜨린다.
 */
class SongContractGatewayTest {

  /** plpgsql {@code RAISE EXCEPTION} — 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  @Test
  @DisplayName("SQLState P0001은 contract-rejected로 옮긴다")
  void mapsRaiseExceptionToContractRejected() {
    SongContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException("회차 범위 해석 불가: 第1話", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.registerSong(21L, "Memories", "", "ED", "第1話", "김민우"))
        .isInstanceOf(SongException.class)
        .extracting(exception -> ((SongException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_REJECTED);
  }

  /** 계약이 준 문면(받는 형태 안내 포함)이 진단 값으로 실려야 화면이 입력칸 자리에 그 안내를 그린다. */
  @Test
  @DisplayName("계약이 준 문면을 detail로 나른다")
  void carriesContractMessageAsDetail() {
    SongContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException(
                    "회차 범위 해석 불가(N · N-M · N- 를 쉼표로 잇는다)", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.registerSong(21L, "Memories", "", "ED", "第1話", "김민우"))
        .hasMessageContaining("회차 범위 해석 불가");
  }

  /** 연결·타임아웃에는 SQLState가 없다 — 그 없음이 곧 「지금 안 된다」의 표지다. */
  @Test
  @DisplayName("SQLState가 없는 실패는 upstream-unavailable로 옮긴다")
  void mapsConnectionFailureToUpstreamUnavailable() {
    SongContractGateway gateway =
        gatewayThrowing(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(() -> gateway.enqueueApprove(UUID.randomUUID(), "김민우"))
        .isInstanceOf(SongException.class)
        .extracting(exception -> ((SongException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 다른 SQLState는 계약의 판정이 아니다 — 제약 위반·구문 오류를 「규칙이 갈렸다」로 읽으면 화면이 잘못된 안내를 낸다. */
  @Test
  @DisplayName("P0001이 아닌 SQLState도 upstream-unavailable로 옮긴다")
  void mapsOtherSqlStatesToUpstreamUnavailable() {
    SongContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call", "SELECT 1", new SQLException("syntax error", "42601")));

    assertThatThrownBy(() -> gateway.enqueueReject(UUID.randomUUID(), "김민우"))
        .isInstanceOf(SongException.class)
        .extracting(exception -> ((SongException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 취소와 소화의 경합 — 규칙 갈림이 아니라 늦음이라 {@code command-consumed}로 옮긴다(케이스 23). */
  @Test
  @DisplayName("회수 중 «이미 소화된 명령» 거부는 command-consumed로 옮긴다")
  void mapsConsumedRejectionToCommandConsumed() {
    SongContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException(
                    "ERROR: 이미 소화된 명령은 취소 대상이 아니다(회수는 역방향 명령 적재로 한다): x",
                    RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.cancelJudgment(UUID.randomUUID(), "김민우"))
        .isInstanceOf(SongException.class)
        .extracting(exception -> ((SongException) exception).getErrorCode())
        .isEqualTo(ErrorCode.COMMAND_CONSUMED);
  }

  /** 문면 대조는 경합 폴백 전용이다 — 다른 거부 문면은 그대로 계약 거부로 남는다. */
  @Test
  @DisplayName("회수 중 다른 계약 거부는 contract-rejected로 옮긴다")
  void mapsOtherCancelRejectionToContractRejected() {
    SongContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call",
                "SELECT 1",
                new SQLException("행위자 이름은 필수다(취소자 감사)", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.cancelJudgment(UUID.randomUUID(), "김민우"))
        .isInstanceOf(SongException.class)
        .extracting(exception -> ((SongException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_REJECTED);
  }

  /** 깊은 스텁으로 유창한 호출 사슬을 세운다 — 이 테스트가 보는 것은 SQL이 아니라 던져진 예외의 갈래다. */
  private static SongContractGateway gatewayThrowing(RuntimeException failure) {
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(String.class).single())
        .willThrow(failure);
    return new SongContractGateway(
        jdbcClient,
        mock(SongReviewQueueViewRepository.class),
        mock(SongLinkViewRepository.class),
        mock(AdminActivityViewRepository.class),
        new ObjectMapper());
  }
}
