package com.yris.admin.overview.service;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.JobStatusViewRepository;
import com.yris.admin.crossdb.guidegen.repository.JobStatusViewRepository.JobCancelStateRow;
import com.yris.admin.overview.dto.interdomain.result.JobCancelResult;
import com.yris.admin.overview.exception.AnimeOverviewException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 파이프라인 계약의 취소 두 통로에 닿는 자리.
 *
 * <p><strong>판정을 먼저 하고 부른다.</strong> 계약 함수는 늦은 취소를 예외로 거절하는데, 그 예외를 그대로 흘리면 화면은 «이미 끝났다»와 «서버가
 * 고장났다»를 구분할 수 없다. 그래서 부르기 전에 대상 상태를 읽어 종단·소화·부재를 제 사유로 돌려준다.
 *
 * <p><strong>그래도 문면 대조를 남긴다.</strong> 판정과 호출 사이에는 짧은 창이 있고, 그 사이에 러너가 잡을 끝내거나 후속 잡이 명령을 집어 갈 수 있다.
 * 그 경합이 5xx로 새면 화면은 사람에게 «다시 시도하라»고 말하지만 다시 시도해도 결과는 같다 — 접두가 맞는 거절만 좁게 4xx로 옮기고 나머지는 그대로 둔다.
 *
 * <p><strong>스탬프는 같은 트랜잭션에서 다시 읽는다.</strong> 계약 함수는 성공 여부만 돌려주므로 «언제 누가 처음 요청했나»는 표면을 다시 봐야 알고, 커밋
 * 뒤에 읽으면 그 사이의 다른 요청이 끼어 응답이 자기 호출의 결과가 아니게 된다. 그 경계마다 트랜잭션 매니저 이름을 적는 것도 같은 자리의 규율이다 — 근거는 {@code
 * yris-docs/context/backend/cross-database.md}의 매니저 명시 규칙 참조.
 */
@Service
public class CancelContractGateway {

  /** 러너가 이미 끝낸 잡의 상태들 — 취소 통로가 닫히는 쪽이다. 최종 권위는 계약 함수이고 이것은 그 앞의 선차단이다. */
  private static final Set<String> TERMINAL_JOB_STATUSES =
      Set.of("succeeded", "failed", "canceled");

  /** plpgsql이 명시로 던진 거절의 SQLState. 연결·타임아웃 같은 장애와 갈라 보려면 이 값이 기준이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 드라이버가 서버 메시지 앞에 붙이는 머리 — 접두 대조 전에 걷어 낸다. */
  private static final String DRIVER_MESSAGE_PREFIX = "ERROR: ";

  private final JdbcClient guideGenJdbcClient;
  private final JobStatusViewRepository jobStatusViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;

  public CancelContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      JobStatusViewRepository jobStatusViewRepository,
      AdminActivityViewRepository adminActivityViewRepository) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.jobStatusViewRepository = jobStatusViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
  }

  /**
   * 실행 중 잡의 취소를 요청한다.
   *
   * <p>이미 접수된 잡에 다시 요청해도 성공이고, 그때 응답에 실리는 것은 <strong>최초</strong> 스탬프다 — 같은 버튼을 두 번 눌렀다고 «누가 언제 처음
   * 눌렀나»가 바뀌면 감사 기록이 마지막 사람만 기억한다.
   *
   * @param jobId 취소할 잡
   * @param reason 취소 사유(선택). 러너는 읽지 않는다
   * @param actorName 요청자 — 인증 컨텍스트에서 온다
   * @return 접수 스탬프
   */
  @Transactional("guideGenTransactionManager")
  public JobCancelResult requestJobCancel(UUID jobId, String reason, String actorName) {
    JobCancelStateRow state = readJobCancelState(jobId);
    if (TERMINAL_JOB_STATUSES.contains(state.getStatus())) {
      throw AnimeOverviewException.jobTerminal(
          "job %s already finished as %s".formatted(jobId, state.getStatus()));
    }

    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("jobId", jobId);
    parameters.put("actorName", actorName);
    parameters.put("reason", reason);
    callJobCancel(parameters, jobId);

    JobCancelStateRow stamped = readJobCancelState(jobId);
    return new JobCancelResult(stamped.getCancelRequestedAt(), stamped.getCancelRequestedBy());
  }

  /**
   * 미소화 명령을 회수한다.
   *
   * <p>이미 취소된 명령에 다시 취소를 걸어도 성공이다(계약이 최초 스탬프를 유지한다). 응답에 실을 값이 없어 함수 호출 뒤 다시 읽지 않는다.
   *
   * @param commandId 회수할 명령
   * @param reason 취소 사유 — 필수다. 검수 판정을 되돌리는 조작이라 이유가 기록에 남아야 한다
   * @param actorName 취소자 — 인증 컨텍스트에서 온다
   */
  @Transactional("guideGenTransactionManager")
  public void cancelReviewCommand(UUID commandId, String reason, String actorName) {
    AdminActivityView command =
        adminActivityViewRepository
            .findById(commandId)
            .orElseThrow(
                () ->
                    AnimeOverviewException.notFound(
                        "command %s does not exist".formatted(commandId)));
    if (AdminActivityView.STATE_FULFILLED.equals(command.getActivityState())) {
      throw AnimeOverviewException.commandConsumed(
          "command %s was already consumed".formatted(commandId));
    }

    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandId", commandId);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    callCommandCancel(parameters, commandId);
  }

  private JobCancelStateRow readJobCancelState(UUID jobId) {
    return jobStatusViewRepository
        .findCancelState(jobId)
        .orElseThrow(
            () -> AnimeOverviewException.notFound("job %s does not exist".formatted(jobId)));
  }

  private void callJobCancel(Map<String, Object> parameters, UUID jobId) {
    try {
      guideGenJdbcClient
          .sql(ContractFunctionSql.REQUEST_JOB_CANCEL)
          .params(parameters)
          .query(Boolean.class)
          .single();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (startsWith(rejection, ContractFunctionSql.JOB_TERMINAL_MESSAGE)) {
        throw AnimeOverviewException.jobTerminal(
            "job %s finished while cancelling".formatted(jobId));
      }
      if (startsWith(rejection, ContractFunctionSql.JOB_MISSING_MESSAGE)) {
        throw AnimeOverviewException.notFound("job %s does not exist".formatted(jobId));
      }
      throw exception;
    }
  }

  private void callCommandCancel(Map<String, Object> parameters, UUID commandId) {
    try {
      guideGenJdbcClient
          .sql(ContractFunctionSql.CANCEL_REVIEW_COMMAND)
          .params(parameters)
          .query(Boolean.class)
          .single();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (startsWith(rejection, ContractFunctionSql.COMMAND_CONSUMED_MESSAGE)) {
        throw AnimeOverviewException.commandConsumed(
            "command %s was consumed while cancelling".formatted(commandId));
      }
      if (startsWith(rejection, ContractFunctionSql.COMMAND_MISSING_MESSAGE)) {
        throw AnimeOverviewException.notFound("command %s does not exist".formatted(commandId));
      }
      // 등장인물 결정은 취소 사유가 필수다 — 앞의 공백 검사가 못 거르는 공백(NBSP 등)만 남은 사유를 계약이 형태 위반으로 거절한다.
      if (startsWith(rejection, ContractFunctionSql.CHARACTER_SHAPE_VIOLATION_MESSAGE)) {
        throw AnimeOverviewException.invalidRequest(
            sentence(rejection, ContractFunctionSql.CHARACTER_SHAPE_VIOLATION_MESSAGE));
      }
      // 취소 함수의 등장인물 거부는 «이미 반영된 결정» 하나다 — 판정과 호출 사이에 소화가 끼어든 경합이다.
      if (startsWith(rejection, ContractFunctionSql.CHARACTER_DECISION_REJECTED_MESSAGE)) {
        throw AnimeOverviewException.commandConsumed(
            "command %s was consumed while cancelling".formatted(commandId));
      }
      throw exception;
    }
  }

  /**
   * 계약이 명시로 던진 거절의 문면.
   *
   * <p>장애(연결·타임아웃)는 문면이 없다 — 그때 {@code null}을 내면 부르는 쪽이 원래 예외를 그대로 올려 5xx가 된다. 요청을 고쳐도 낫지 않는 실패에는
   * 오류 카탈로그의 자리가 없기 때문이다.
   */
  private static String rejectionMessage(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        // 서버 오류 메시지의 메시지 필드가 있으면 그것을 읽는다 — 드라이버 문면에는 머리와 PL/pgSQL 위치 줄이 붙는다.
        if (sqlException instanceof PSQLException psqlException
            && psqlException.getServerErrorMessage() != null
            && psqlException.getServerErrorMessage().getMessage() != null) {
          return psqlException.getServerErrorMessage().getMessage();
        }
        return sqlException.getMessage();
      }
    }
    return null;
  }

  /** 드라이버 머리를 걷고 접두를 본다 — 문면 전체가 아니라 앞부분만 대조해 사유 갈래만 읽는다. */
  private static boolean startsWith(String rejection, String prefix) {
    return rejection != null && withoutDriverHead(rejection).startsWith(prefix);
  }

  /** 머리말 뒤 사람이 읽는 문장 — 응답의 {@code detail}이 된다. 위치 줄은 싣지 않는다. */
  private static String sentence(String rejection, String prefix) {
    return withoutDriverHead(rejection)
        .substring(prefix.length())
        .lines()
        .findFirst()
        .orElse("")
        .trim();
  }

  private static String withoutDriverHead(String rejection) {
    return rejection.startsWith(DRIVER_MESSAGE_PREFIX)
        ? rejection.substring(DRIVER_MESSAGE_PREFIX.length())
        : rejection;
  }
}
