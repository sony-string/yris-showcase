package com.yris.cowatch.catalog;

import java.sql.SQLException;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ArgumentPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcOperations;

/**
 * 문장 하나의 결과 — 성공이거나, 위반한 SQLSTATE와 제약 이름.
 *
 * <p>제약 이름은 드라이버 오류 본문에서 읽는다. 어드민의 409 변환·재배치 코드가 같은 이름을 상수로 쓰므로, 표 검사는 SQLSTATE만이 아니라 이름까지 고정한다.
 *
 * @param sqlState 성공이면 {@code null}
 * @param constraint 위반한 제약·인덱스 이름. 성공이거나 제약 위반이 아니면 {@code null}
 */
record SqlOutcome(String sqlState, String constraint) {

  static final SqlOutcome OK = new SqlOutcome(null, null);

  static SqlOutcome violation(String sqlState, String constraint) {
    return new SqlOutcome(sqlState, constraint);
  }

  static SqlOutcome denied() {
    return new SqlOutcome("42501", null);
  }

  /**
   * 열린 트랜잭션 안에서 문장을 세이브포인트로 감싸 돌린다.
   *
   * <p>PostgreSQL은 문장 하나가 실패하면 트랜잭션 전체가 중단돼 뒤 문장이 모두 25P02로 떨어진다. 세이브포인트로 되감아야 한 테스트에서 위반 뒤의 상태를
   * 이어서 볼 수 있다.
   */
  static SqlOutcome inSavepoint(JdbcOperations jdbc, String sql, Object... args) {
    jdbc.execute("SAVEPOINT probe");
    try {
      run(jdbc, sql, args);
      jdbc.execute("RELEASE SAVEPOINT probe");
      return OK;
    } catch (DataAccessException e) {
      jdbc.execute("ROLLBACK TO SAVEPOINT probe");
      return of(e);
    }
  }

  /** 자동 커밋 연결에서 문장을 돌린다 — 세이브포인트가 필요 없는 권한 검사용. */
  static SqlOutcome autocommit(JdbcOperations jdbc, String sql, Object... args) {
    try {
      run(jdbc, sql, args);
      return OK;
    } catch (DataAccessException e) {
      return of(e);
    }
  }

  /** 행을 돌려주든(SELECT·RETURNING) 아니든 같은 길로 돌린다 — {@code executeUpdate}는 행이 오면 0100E로 실패한다. */
  private static void run(JdbcOperations jdbc, String sql, Object... args) {
    jdbc.execute(
        sql,
        (java.sql.PreparedStatement statement) -> {
          new ArgumentPreparedStatementSetter(args).setValues(statement);
          return statement.execute();
        });
  }

  private static SqlOutcome of(DataAccessException e) {
    Throwable cause = e;
    while (cause != null && !(cause instanceof SQLException)) {
      cause = cause.getCause();
    }
    if (!(cause instanceof SQLException sqlException)) {
      throw e;
    }
    String constraint = null;
    if (sqlException instanceof PSQLException psql) {
      ServerErrorMessage message = psql.getServerErrorMessage();
      constraint = message == null ? null : message.getConstraint();
    }
    return new SqlOutcome(sqlException.getSQLState(), constraint);
  }
}
