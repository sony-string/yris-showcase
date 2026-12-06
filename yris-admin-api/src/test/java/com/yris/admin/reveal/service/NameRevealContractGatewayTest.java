package com.yris.admin.reveal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.reveal.exception.NameRevealException;
import com.yris.admin.reveal.service.NameRevealContractGateway.ConflictRejection;
import java.sql.SQLException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 계약 함수 실패가 <strong>머리말로 갈리는가</strong> — 충돌·고칠 수 없음·고정 아님·형식, 모르는 거절(서버 결함), 장애.
 *
 * <p>거절 쪽은 통합 시험이 실제 계약 함수 위에서도 본다. 여기서만 볼 수 있는 것은 장애와 모르는 거절이다 — SQLState가 없는 실패를 실제 DB로 만들려면 연결을
 * 끊어야 하고, 그 조작은 컨테이너를 공유하는 다른 시험까지 무너뜨린다.
 */
class NameRevealContractGatewayTest {

  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  @Test
  @DisplayName("reveal-conflict: 는 충돌 거절로 올린다(지금 줄을 싣는 것은 부르는 쪽)")
  void conflictPrefixBecomesConflictRejection() {
    NameRevealContractGateway gateway = gatewayRejecting("ERROR: reveal-conflict: 묶음의 줄이 바뀌었다");

    assertThatThrownBy(() -> gateway.save(7L, "g", "[]", "admin-example", "r"))
        .isInstanceOf(ConflictRejection.class)
        .hasMessage("묶음의 줄이 바뀌었다");
  }

  /**
   * 드라이버 예외 문면에는 서버 언어를 따르는 머리와 PL/pgSQL 위치 줄이 붙는다 — 머리말은 서버 오류 메시지의 메시지 필드로 대조하고, 응답 문장에는 머리말 뒤
   * 문장만 싣는다.
   */
  @Test
  @DisplayName("서버 오류 메시지 필드로 머리말을 대조하고 detail에는 위치 줄 없이 문장만 싣는다")
  void readsServerMessageFieldAndKeepsOnlyTheSentence() {
    PSQLException rejection =
        new PSQLException(
            new ServerErrorMessage(
                "S오류\0VERROR\0CP0001\0Mreveal-not-editable: 고칠 수 없는 이름이다: 7:clue:x\0"
                    + "WPL/pgSQL function name_reveal_rows(bigint,text,jsonb,text,boolean)"
                    + " line 81 at RAISE\0"));
    NameRevealContractGateway gateway =
        gatewayThrowing(new UncategorizedSQLException("call", "SELECT 1", rejection));

    assertThat(rejection.getMessage()).as("드라이버 문면에는 위치 줄이 붙는다").contains("line 81");
    assertThatThrownBy(() -> gateway.preview(7L, "g", "[]"))
        .isInstanceOfSatisfying(
            NameRevealException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.REVEAL_NOT_EDITABLE);
              assertThat(exception.getMessage()).isEqualTo("고칠 수 없는 이름이다: 7:clue:x");
            });
  }

  @Test
  @DisplayName(
      "reveal-not-editable: 400 · reveal-not-pinned: 409 · reveal-invalid: 400 invalid-request")
  void prefixesMapToTheirSlugs() {
    assertThatThrownBy(
            () ->
                gatewayRejecting("ERROR: reveal-not-editable: 고칠 수 없는 이름이다: 7:clue:x")
                    .preview(7L, "g", "[]"))
        .extracting(exception -> ((NameRevealException) exception).getErrorCode())
        .isEqualTo(ErrorCode.REVEAL_NOT_EDITABLE);
    assertThatThrownBy(
            () ->
                gatewayRejecting("reveal-not-pinned: 사람이 고정한 줄이 아니다: x")
                    .revert(7L, "g", "[]", "admin-example", "r"))
        .extracting(exception -> ((NameRevealException) exception).getErrorCode())
        .isEqualTo(ErrorCode.REVEAL_NOT_PINNED);
    assertThatThrownBy(
            () ->
                gatewayRejecting("ERROR: reveal-invalid: 사유는 필수다")
                    .save(7L, "g", "[]", "admin-example", "r"))
        .extracting(exception -> ((NameRevealException) exception).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }

  /** 케이스 24 — 머리말이 맞지 않는 거절은 서버 결함이라 원래 예외 그대로다(500). */
  @Test
  @DisplayName("모르는 P0001은 원래 예외를 그대로 올린다")
  void unknownRejectionPropagates() {
    assertThatThrownBy(
            () -> gatewayRejecting("ERROR: 알 수 없는 거절").save(7L, "g", "[]", "admin-example", "r"))
        .isInstanceOf(UncategorizedSQLException.class);
  }

  /** 케이스 24 — 연결·시간 초과에는 SQLState가 없다. */
  @Test
  @DisplayName("SQLState가 없는 실패는 502 contract-unavailable이다")
  void connectionFailureIsContractUnavailable() {
    assertThatThrownBy(
            () ->
                gatewayThrowing(new DataAccessResourceFailureException("connection refused"))
                    .preview(7L, "g", "[]"))
        .extracting(exception -> ((NameRevealException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_UNAVAILABLE);
  }

  @Test
  @DisplayName("P0001이 아닌 SQLState도 contract-unavailable이다")
  void otherSqlStateIsContractUnavailable() {
    assertThatThrownBy(
            () ->
                gatewayThrowing(
                        new UncategorizedSQLException(
                            "call",
                            "SELECT 1",
                            new SQLException("function does not exist", "42883")))
                    .save(7L, "g", "[]", "admin-example", "r"))
        .extracting(exception -> ((NameRevealException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_UNAVAILABLE);
  }

  private static NameRevealContractGateway gatewayRejecting(String message) {
    return gatewayThrowing(
        new UncategorizedSQLException(
            "call", "SELECT 1", new SQLException(message, RAISE_EXCEPTION_SQL_STATE)));
  }

  /** 깊은 스텁으로 유창한 호출 사슬을 세운다 — 이 시험이 보는 것은 SQL이 아니라 던져진 예외의 갈래다. */
  private static NameRevealContractGateway gatewayThrowing(RuntimeException failure) {
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(String.class).single())
        .willThrow(failure);
    return new NameRevealContractGateway(jdbcClient);
  }
}
