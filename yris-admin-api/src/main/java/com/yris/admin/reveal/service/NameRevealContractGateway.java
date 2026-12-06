package com.yris.admin.reveal.service;

import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.reveal.exception.NameRevealException;
import java.io.Serial;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 회차 미리보기·저장·되돌리기가 파이프라인 계약에 닿는 <strong>유일한 창구</strong> — 함수를 한 번 부르고 거절을 응답 갈래로 옮긴다.
 *
 * <p>잠금·열 때 본 값과의 비교·쓰기는 계약 함수가 한 트랜잭션에서 끝낸다. 어드민은 잠그지 않고 미리 판정하지도 않는다 — 판정 재료(묶음의 지금 줄 집합)를 가진 것이
 * 계약이고, 거절 문면의 머리말이 갈래다.
 *
 * <p><strong>충돌은 여기서 응답으로 만들지 않는다.</strong> 충돌 응답은 지금 줄을 실어야 하는데, 거절된 트랜잭션은 이미 중단돼 다시 읽을 수 없다 — 이
 * 메서드가 예외로 끝나 되돌림이 끝난 뒤 부르는 쪽이 새 읽기 트랜잭션에서 읽는다. 그래서 충돌만 {@link ConflictRejection}으로 올린다.
 *
 * <p>트랜잭션 매니저 이름을 매번 적는 규율의 근거는 {@code yris-docs/context/backend/cross-database.md} 참조.
 */
@Service
public class NameRevealContractGateway {

  /** plpgsql이 명시로 던진 거절의 SQLState. 연결·타임아웃 같은 장애와 갈라 보려면 이 값이 기준이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 드라이버가 서버 메시지 앞에 붙이는 머리 — 서버 메시지 필드를 못 읽을 때만 걷어 낸다. */
  private static final String DRIVER_MESSAGE_PREFIX = "ERROR: ";

  private final JdbcClient guideGenJdbcClient;

  public NameRevealContractGateway(@Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient) {
    this.guideGenJdbcClient = guideGenJdbcClient;
  }

  /**
   * 미리보기 — 아무것도 쓰지 않는다.
   *
   * @param rows 계약 인자 원소의 JSON 배열
   * @return 계약 결과 JSON 원문
   * @throws ConflictRejection 묶음의 줄 집합·값이 열 때와 다르다
   * @throws NameRevealException 형식 400 · 고칠 수 없는 이름 400 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public String preview(long animeId, String groupKey, String rows) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("groupKey", groupKey);
    parameters.put("rows", rows);
    return call(ContractFunctionSql.PREVIEW_NAME_REVEAL, parameters);
  }

  /**
   * 저장 — 함수 한 번이 트랜잭션 한 번이라 전부 아니면 전무다.
   *
   * @throws ConflictRejection 묶음의 줄 집합·값이 열 때와 다르다
   * @throws NameRevealException 형식 400 · 고칠 수 없는 이름 400 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public String save(long animeId, String groupKey, String rows, String actorName, String reason) {
    return call(
        ContractFunctionSql.SAVE_NAME_REVEAL,
        writeParameters(animeId, groupKey, rows, actorName, reason));
  }

  /**
   * 자동값 되돌리기.
   *
   * @throws ConflictRejection 묶음의 줄 집합·값이 열 때와 다르다
   * @throws NameRevealException 형식 400 · 고정 줄 아님 409 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public String revert(
      long animeId, String groupKey, String rows, String actorName, String reason) {
    return call(
        ContractFunctionSql.REVERT_NAME_REVEAL,
        writeParameters(animeId, groupKey, rows, actorName, reason));
  }

  private static Map<String, Object> writeParameters(
      long animeId, String groupKey, String rows, String actorName, String reason) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("groupKey", groupKey);
    parameters.put("rows", rows);
    parameters.put("actorName", actorName);
    parameters.put("reason", reason);
    return parameters;
  }

  /**
   * 계약 호출을 감싼다.
   *
   * <p>plpgsql이 명시로 던진 거절은 머리말로 갈래를 고르고, 응답의 {@code detail}에는 머리말 뒤 사람이 읽는 문장만 싣는다. 머리말이 맞지 않는 거절은
   * 서버 결함이라 원래 예외를 그대로 올린다(500). 그 밖의 실패(연결·타임아웃·권한)는 {@code contract-unavailable}이다 — 그대로 흘리면 전역
   * 어드바이스가 Spring 4xx 경로에서 «요청이 틀렸다»로 덮을 수 있다.
   */
  private String call(String sql, Map<String, Object> parameters) {
    try {
      return guideGenJdbcClient.sql(sql).params(parameters).query(String.class).single();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (rejection == null) {
        throw NameRevealException.contractUnavailable(rootMessage(exception));
      }
      if (rejection.startsWith(ContractFunctionSql.REVEAL_CONFLICT_MESSAGE)) {
        throw new ConflictRejection(
            sentence(rejection, ContractFunctionSql.REVEAL_CONFLICT_MESSAGE));
      }
      if (rejection.startsWith(ContractFunctionSql.REVEAL_NOT_EDITABLE_MESSAGE)) {
        throw NameRevealException.notEditable(
            sentence(rejection, ContractFunctionSql.REVEAL_NOT_EDITABLE_MESSAGE));
      }
      if (rejection.startsWith(ContractFunctionSql.REVEAL_NOT_PINNED_MESSAGE)) {
        throw NameRevealException.notPinned(
            sentence(rejection, ContractFunctionSql.REVEAL_NOT_PINNED_MESSAGE));
      }
      if (rejection.startsWith(ContractFunctionSql.REVEAL_INVALID_MESSAGE)) {
        throw NameRevealException.invalidRequest(
            sentence(rejection, ContractFunctionSql.REVEAL_INVALID_MESSAGE));
      }
      throw exception;
    }
  }

  /**
   * 계약이 명시로 던진 거절의 문면. 장애는 문면이 없어 {@code null}이다.
   *
   * <p>서버 오류 메시지의 메시지 필드를 먼저 읽는다 — 드라이버의 예외 문면에는 서버 언어를 따르는 머리(«ERROR: »)와 PL/pgSQL 위치 줄이 붙어, 머리말
   * 대조와 응답 문장을 둘 다 흐린다. 그 필드가 없으면 예외 문면의 첫 줄에서 머리를 걷는다.
   */
  private static String rejectionMessage(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        if (sqlException instanceof PSQLException psqlException) {
          ServerErrorMessage serverError = psqlException.getServerErrorMessage();
          if (serverError != null && serverError.getMessage() != null) {
            return serverError.getMessage();
          }
        }
        String message = sqlException.getMessage();
        if (message == null) {
          return "";
        }
        String firstLine = message.lines().findFirst().orElse("");
        return firstLine.startsWith(DRIVER_MESSAGE_PREFIX)
            ? firstLine.substring(DRIVER_MESSAGE_PREFIX.length())
            : firstLine;
      }
    }
    return null;
  }

  /** 머리말 뒤 사람이 읽는 문장 — 응답의 {@code detail}이 된다. */
  private static String sentence(String rejection, String prefix) {
    return rejection.substring(prefix.length()).trim();
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  /**
   * 계약의 충돌 거절 — 묶음의 지금 줄을 실은 응답으로 바꾸는 것은 부르는 쪽이다(되돌림이 끝난 뒤 새 읽기 트랜잭션에서).
   *
   * <p>런타임 예외라 이 트랜잭션은 되돌려진다 — 계약 함수가 이미 아무것도 쓰지 않았지만, 중단된 트랜잭션을 커밋하려 들지 않게 한다.
   */
  static final class ConflictRejection extends RuntimeException {

    @Serial private static final long serialVersionUID = 1L;

    ConflictRejection(String rejection) {
      super(rejection);
    }
  }
}
