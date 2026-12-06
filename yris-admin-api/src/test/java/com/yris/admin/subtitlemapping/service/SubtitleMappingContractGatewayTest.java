package com.yris.admin.subtitlemapping.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.AnimeSeasonAxisViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleAbsenceQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleMappingViewRepository;
import com.yris.admin.subtitlemapping.exception.SubtitleMappingException;
import java.sql.SQLException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 계약 호출의 <strong>두 가지 약속</strong> — 실패가 두 갈래로 갈리는가, 소스 키가 회차에 고정되는가.
 *
 * <p>실패 갈래의 근거는 {@code GlossaryContractGatewayTest}와 같다 — 규칙이 갈린 실패는 재시도가 영영 실패하고 장애는 재시도가 곧 복구다.
 * 거부 쪽은 통합 테스트가 실제 계약 함수 위에서도 보고, 여기서만 볼 수 있는 것은 장애 쪽이다.
 *
 * <p>소스 키 고정(ARCH §6 D-8)은 <strong>여기서만</strong> 단위로 본다 — 키가 비면 계약은 주소를 키로 삼아 재매핑마다 새 행이 쌓이는데, 그 증식
 * 자체는 통합 테스트(멱등 케이스)가 실제 업서트로 보고, 여기는 게이트웨이가 넘기는 인자를 고정한다.
 */
class SubtitleMappingContractGatewayTest {

  /** plpgsql {@code RAISE EXCEPTION} — 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  private static final String FILE_URL = "https://subs.example/entry/1001/files/one-piece-02.ja.srt";

  @Test
  @DisplayName("소스 키를 회차 고정 값 manual:{회차}로 넘긴다 — 생략하면 재매핑이 행을 갈아 끼우지 못한다")
  void sendsEpisodeFixedSourceKey() {
    JdbcClient.StatementSpec statementSpec = successfulStatementSpec();
    JdbcClient jdbcClient = mock(JdbcClient.class);
    given(jdbcClient.sql(ContractFunctionSql.MAP_SUBTITLE_FILE)).willReturn(statementSpec);

    gateway(jdbcClient).mapSubtitleFile(21L, 2, FILE_URL, "김민우");

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Map<String, Object>> parameters = ArgumentCaptor.forClass(Map.class);
    then(statementSpec).should().params(parameters.capture());
    assertThat(parameters.getValue())
        .containsEntry("animeId", 21L)
        .containsEntry("episodeOrdinal", 2)
        .containsEntry("fileUrl", FILE_URL)
        .containsEntry("sourceKey", "manual:2")
        .containsEntry("actorName", "김민우");
  }

  /** 주소 결손도 계약 거부로 일원화한다(ARCH §5) — 게이트웨이가 선검증으로 계약을 가로막으면 안 된다. */
  @Test
  @DisplayName("빈 주소도 선검증 없이 계약까지 나른다")
  void passesAbsentUrlThroughToContract() {
    JdbcClient.StatementSpec statementSpec = successfulStatementSpec();
    JdbcClient jdbcClient = mock(JdbcClient.class);
    given(jdbcClient.sql(anyString())).willReturn(statementSpec);

    assertThatCode(() -> gateway(jdbcClient).mapSubtitleFile(21L, 2, null, "김민우"))
        .doesNotThrowAnyException();

    then(statementSpec).should().params(anyMap());
  }

  @Test
  @DisplayName("SQLState P0001은 contract-rejected로 옮기고 계약 사유 원문을 detail로 나른다")
  void mapsRaiseExceptionToContractRejected() {
    SubtitleMappingContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException(
                "call", "SELECT 1", new SQLException("축에 없는 회차다: 13", RAISE_EXCEPTION_SQL_STATE)));

    assertThatThrownBy(() -> gateway.mapSubtitleFile(21L, 13, FILE_URL, "김민우"))
        .isInstanceOf(SubtitleMappingException.class)
        .hasMessageContaining("축에 없는 회차다: 13")
        .extracting(exception -> ((SubtitleMappingException) exception).getErrorCode())
        .isEqualTo(ErrorCode.CONTRACT_REJECTED);
  }

  /** 연결·타임아웃에는 SQLState가 없다 — 그 없음이 곧 「지금 안 된다」의 표지다. */
  @Test
  @DisplayName("SQLState가 없는 실패는 upstream-unavailable로 옮긴다")
  void mapsConnectionFailureToUpstreamUnavailable() {
    SubtitleMappingContractGateway gateway =
        gatewayThrowing(new DataAccessResourceFailureException("connection refused"));

    assertThatThrownBy(() -> gateway.mapSubtitleFile(21L, 2, FILE_URL, "김민우"))
        .isInstanceOf(SubtitleMappingException.class)
        .extracting(exception -> ((SubtitleMappingException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 다른 SQLState는 계약의 판정이 아니다 — 제약 위반·구문 오류를 「규칙이 갈렸다」로 읽으면 화면이 잘못된 안내를 낸다. */
  @Test
  @DisplayName("P0001이 아닌 SQLState도 upstream-unavailable로 옮긴다")
  void mapsOtherSqlStatesToUpstreamUnavailable() {
    SubtitleMappingContractGateway gateway =
        gatewayThrowing(
            new UncategorizedSQLException("call", "SELECT 1", new SQLException("syntax", "42601")));

    assertThatThrownBy(() -> gateway.mapSubtitleFile(21L, 2, FILE_URL, "김민우"))
        .isInstanceOf(SubtitleMappingException.class)
        .extracting(exception -> ((SubtitleMappingException) exception).getErrorCode())
        .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
  }

  /** 유창한 호출 사슬을 손으로 세운다 — 인자 캡처가 필요해 깊은 스텁 대신 단계별 목을 쓴다. */
  private static JdbcClient.StatementSpec successfulStatementSpec() {
    JdbcClient.StatementSpec statementSpec = mock(JdbcClient.StatementSpec.class);
    @SuppressWarnings("unchecked")
    JdbcClient.MappedQuerySpec<String> querySpec = mock(JdbcClient.MappedQuerySpec.class);
    given(statementSpec.params(anyMap())).willReturn(statementSpec);
    given(statementSpec.query(String.class)).willReturn(querySpec);
    given(querySpec.single()).willReturn("t");
    return statementSpec;
  }

  private static SubtitleMappingContractGateway gatewayThrowing(RuntimeException failure) {
    JdbcClient.StatementSpec statementSpec = mock(JdbcClient.StatementSpec.class);
    @SuppressWarnings("unchecked")
    JdbcClient.MappedQuerySpec<String> querySpec = mock(JdbcClient.MappedQuerySpec.class);
    given(statementSpec.params(anyMap())).willReturn(statementSpec);
    given(statementSpec.query(String.class)).willReturn(querySpec);
    given(querySpec.single()).willThrow(failure);
    JdbcClient jdbcClient = mock(JdbcClient.class);
    given(jdbcClient.sql(anyString())).willReturn(statementSpec);
    return gateway(jdbcClient);
  }

  private static SubtitleMappingContractGateway gateway(JdbcClient jdbcClient) {
    return new SubtitleMappingContractGateway(
        jdbcClient,
        mock(OnboardingRegistrationViewRepository.class),
        mock(AnimeSeasonAxisViewRepository.class),
        mock(SubtitleMappingViewRepository.class),
        mock(SubtitleAbsenceQueueViewRepository.class));
  }
}
