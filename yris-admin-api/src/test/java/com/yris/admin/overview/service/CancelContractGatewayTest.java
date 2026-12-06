package com.yris.admin.overview.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 일반 취소 통로가 <strong>등장인물 결정의 거절</strong>을 4xx로 접는가(SPEC-FDH-355-identity-api).
 *
 * <p>작품 개요의 대기 명령 카드는 등장인물 결정도 보여 주고 이 통로로 취소한다. 등장인물 결정의 거절 문면은 다른 머리말을 달고 나오므로, 그 머리말을 모르면 계약의
 * 거절이 5xx로 샌다. 형태 위반은 통합 시험이 실제 계약 위에서도 본다. 여기서만 볼 수 있는 것은 판정과 호출 사이에 소화가 끼어든 경합이다.
 */
class CancelContractGatewayTest {

  private static final UUID COMMAND_ID = UUID.fromString("1d6c0000-0000-4000-8000-000000000001");

  @Test
  @DisplayName("등장인물 결정의 형태 위반은 400 invalid-request이고 detail은 위치 줄 없는 머리말 뒤 문장이다")
  void shapeViolationIsInvalidRequest() {
    PSQLException rejection =
        new PSQLException(
            new ServerErrorMessage(
                "SERROR\0VERROR\0CP0001\0M등장인물 결정 형태 위반: 취소 사유가 비었다 — 등장인물 결정의 취소에는 사유가 필요하다\0"
                    + "WPL/pgSQL function contract.cancel_review_command(uuid,text,text) line 30 at RAISE\0"));

    assertThatThrownBy(
            () -> gatewayThrowing(rejection).cancelReviewCommand(COMMAND_ID, " ", "admin"))
        .isInstanceOfSatisfying(
            YrisException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(exception.getMessage()).isEqualTo("취소 사유가 비었다 — 등장인물 결정의 취소에는 사유가 필요하다");
            });
  }

  /** 판정 때는 대기였는데 호출 때 반영돼 있었다 — 다시 시도해도 결과가 같으니 5xx가 아니다. */
  @Test
  @DisplayName("이미 반영된 등장인물 결정의 거부는 409 command-consumed다")
  void appliedDecisionIsCommandConsumed() {
    SQLException rejection =
        new SQLException(
            "ERROR: 등장인물 결정 거부: 이미 반영된 결정은 취소할 수 없다 — 반대 결정(풀기 · 지정 해제 · 공개 회차 해제)을 내린다: "
                + COMMAND_ID,
            "P0001");

    assertThatThrownBy(
            () -> gatewayThrowing(rejection).cancelReviewCommand(COMMAND_ID, "사유", "admin"))
        .isInstanceOfSatisfying(
            YrisException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COMMAND_CONSUMED));
  }

  /** 깊은 스텁으로 유창한 호출 사슬을 세운다 — 판정은 대기 상태로 통과하고, 계약 호출이 거절한다. */
  private static CancelContractGateway gatewayThrowing(SQLException rejection) {
    AdminActivityView pending = mock(AdminActivityView.class);
    given(pending.getActivityState()).willReturn(AdminActivityView.STATE_OPEN);
    AdminActivityViewRepository repository = mock(AdminActivityViewRepository.class);
    given(repository.findById(any())).willReturn(Optional.of(pending));
    JdbcClient jdbcClient = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    given(jdbcClient.sql(anyString()).params(anyMap()).query(Boolean.class).single())
        .willThrow(new UncategorizedSQLException("cancel", "SELECT 1", rejection));
    return new CancelContractGateway(jdbcClient, null, repository);
  }
}
