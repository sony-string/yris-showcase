package com.yris.cowatch.common.realtime;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * 순간 장애 판정 — 다시 하면 나을 수 있는 저장소 실패만 참이다. 구독 처리의 재시도와 접속 상태의 훅 재시도가 같은 판정을 쓴다.
 *
 * <p>참: 시간 초과({@link org.springframework.dao.QueryTimeoutException} 포함) 계열, 복구 가능 계열, 자원 실패(Redis
 * 연결 실패·DB 연결 풀 대기 초과의 부모 — 스프링 분류로는 비일시 계열이라 따로 적는다), 트랜잭션을 시작하지 못함(DB 연결을 못 얻음). 거짓: Lua
 * 오류({@code RedisSystemException})·SQL 오류·코드 오류 — 다시 해도 낫지 않는다.
 */
public final class TransientFailures {

  private TransientFailures() {}

  /**
   * @return 순간 장애인지
   */
  public static boolean isTransient(Throwable failure) {
    return failure instanceof TransientDataAccessException
        || failure instanceof RecoverableDataAccessException
        || failure instanceof DataAccessResourceFailureException
        || failure instanceof CannotCreateTransactionException;
  }
}
