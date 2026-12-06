package com.yris.admin.character.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import com.yris.admin.character.exception.CharacterException;
import com.yris.admin.character.service.CharacterDecisionValidator.CharacterDecision;
import com.yris.admin.common.exception.ErrorCode;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.ObjectMapper;

/**
 * 계약 거절이 <strong>머리말로 갈리는가</strong> — 형태 위반 · 대기 중 · 거부, 머리말 없는 거절, 장애(SPEC-FDH-355-identity-api
 * §3.4).
 *
 * <p>머리말 셋은 통합 시험이 실제 계약 함수 위에서도 본다. 여기서만 볼 수 있는 것은 장애와 머리말 없는 거절이다 — SQLState가 없는 실패를 실제 DB로 만들려면
 * 연결을 끊어야 하고, 그 조작은 컨테이너를 공유하는 다른 시험까지 무너뜨린다.
 */
class CharacterContractGatewayTest {

  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  private static final CharacterDecision MERGE =
      new CharacterDecision(
          "entity_merge",
          Map.of("entity_id", "18:character:emilia"),
          Map.of("into", "18:character:satella"),
          "1~3화 가명");

  /** 케이스 12. */
  @Test
  @DisplayName("형태 위반 머리말은 400 invalid-request이고 detail은 머리말 뒤 문장이다")
  void shapeViolationIsInvalidRequest() {
    assertThatThrownBy(
            () ->
                enqueueRejecting("ERROR: 등장인물 결정 형태 위반: 사유가 비었다 — 결정과 해제에는 사유가 필요하다")
                    .enqueue(MERGE, "admin-example"))
        .isInstanceOfSatisfying(
            CharacterException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(exception.getMessage()).isEqualTo("사유가 비었다 — 결정과 해제에는 사유가 필요하다");
            });
  }

  /** 케이스 10 — 화면이 그 줄을 찾아 취소를 안내하려면 걸린 명령 번호가 필드로 와야 한다. */
  @Test
  @DisplayName("대기 중 머리말은 409 decision-pending이고 걸린 명령 번호를 확장 속성에 싣는다")
  void pendingCarriesCommandId() {
    String pending = "5b0e1c52-9c1a-4d55-9f3c-6f3e1d6a0a11";

    assertThatThrownBy(
            () -> enqueueRejecting("ERROR: 등장인물 결정 대기 중: " + pending).enqueue(MERGE, "admin-example"))
        .isInstanceOfSatisfying(
            CharacterException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.DECISION_PENDING);
              assertThat(exception.getMessage()).isEqualTo(pending);
              assertThat(exception.getProperties())
                  .containsEntry(CharacterException.PENDING_COMMAND_ID, pending);
            });
  }

  /** 케이스 11. */
  @Test
  @DisplayName("거부 머리말은 409 contract-rejected이고 detail은 머리말 뒤 문장이다")
  void rejectionIsContractRejected() {
    assertThatThrownBy(
            () ->
                enqueueRejecting("ERROR: 등장인물 결정 거부: 이미 이 인물의 무리 안에 있는 인물로는 묶을 수 없다(순환)")
                    .enqueue(MERGE, "admin-example"))
        .isInstanceOfSatisfying(
            CharacterException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CONTRACT_REJECTED);
              assertThat(exception.getMessage()).isEqualTo("이미 이 인물의 무리 안에 있는 인물로는 묶을 수 없다(순환)");
            });
  }

  /**
   * 드라이버 예외 문면에는 서버 언어를 따르는 머리와 PL/pgSQL 위치 줄이 붙는다 — 머리말은 서버 오류 메시지의 메시지 필드로 대조하고, 응답 문장에는 머리말 뒤
   * 문장만 싣는다.
   */
  @Test
  @DisplayName("서버 오류 메시지 필드로 머리말을 대조하고 detail에는 위치 줄 없이 문장만 싣는다")
  void readsServerMessageField() {
    PSQLException rejection =
        new PSQLException(
            new ServerErrorMessage(
                "S오류\0VERROR\0CP0001\0M등장인물 결정 거부: 인물 엔티티가 없다: 18:character:gone\0"
                    + "WPL/pgSQL function contract.enqueue_review_command(text,jsonb,jsonb,text,text,text)"
                    + " line 355 at RAISE\0"));
    CharacterContractGateway gateway =
        enqueueThrowing(new UncategorizedSQLException("call", "SELECT 1", rejection));

    assertThat(rejection.getMessage()).as("드라이버 문면에는 위치 줄이 붙는다").contains("line 355");
    assertThatThrownBy(() -> gateway.enqueue(MERGE, "admin-example"))
        .isInstanceOfSatisfying(
            CharacterException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CONTRACT_REJECTED);
              assertThat(exception.getMessage()).isEqualTo("인물 엔티티가 없다: 18:character:gone");
            });
  }

  /** 머리말이 없어도 P0001은 계약의 거절이다 — 재시도가 영영 실패하므로 장애로 접지 않는다. */
  @Test
  @DisplayName("머리말 없는 P0001은 문면 전체를 실은 contract-rejected다")
  void unprefixedRejectionIsContractRejected() {
    assertThatThrownBy(() -> enqueueRejecting("ERROR: 행위자 이름은 필수다(판정자 감사)").enqueue(MERGE, " "))
        .isInstanceOfSatisfying(
            CharacterException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CONTRACT_REJECTED);
              assertThat(exception.getMessage()).isEqualTo("행위자 이름은 필수다(판정자 감사)");
            });
  }

  /** 취소 함수의 거부 머리말은 «이미 반영됐다» 한 갈래다 — 판정과 호출 사이에 소화가 끼어든 경합이다. */
  @Test
  @DisplayName("취소의 거부 머리말은 409 command-consumed다")
  void cancelRejectionIsCommandConsumed() {
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(Boolean.class).single())
        .willThrow(p0001("ERROR: 등장인물 결정 거부: 이미 반영된 결정은 취소할 수 없다 — 반대 결정을 내린다: x"));

    assertThatThrownBy(() -> gateway(jdbcClient).cancel(UUID.randomUUID(), "사유", "admin-example"))
        .extracting(exception -> ((CharacterException) exception).getErrorCode())
        .isEqualTo(ErrorCode.COMMAND_CONSUMED);
  }

  @Test
  @DisplayName("SQLState가 없는 실패와 P0001이 아닌 SQLState는 503 upstream-unavailable이다")
  void outageIsUpstreamUnavailable() {
    assertThatThrownBy(
            () ->
                enqueueThrowing(new DataAccessResourceFailureException("connection refused"))
                    .enqueue(MERGE, "admin-example"))
        .extracting(exception -> ((CharacterException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
    assertThatThrownBy(
            () ->
                enqueueThrowing(
                        new UncategorizedSQLException(
                            "call",
                            "SELECT 1",
                            new SQLException("function does not exist", "42883")))
                    .enqueue(MERGE, "admin-example"))
        .extracting(exception -> ((CharacterException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  private static CharacterContractGateway enqueueRejecting(String message) {
    return enqueueThrowing(p0001(message));
  }

  private static UncategorizedSQLException p0001(String message) {
    return new UncategorizedSQLException(
        "call", "SELECT 1", new SQLException(message, RAISE_EXCEPTION_SQL_STATE));
  }

  /** 깊은 스텁으로 유창한 호출 사슬을 세운다 — 이 시험이 보는 것은 SQL이 아니라 던져진 예외의 갈래다. */
  private static CharacterContractGateway enqueueThrowing(RuntimeException failure) {
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(UUID.class).single())
        .willThrow(failure);
    return gateway(jdbcClient);
  }

  private static CharacterContractGateway gateway(JdbcClient jdbcClient) {
    return new CharacterContractGateway(jdbcClient, null, null, null, new ObjectMapper());
  }
}
