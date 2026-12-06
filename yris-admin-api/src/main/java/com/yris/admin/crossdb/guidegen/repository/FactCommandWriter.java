package com.yris.admin.crossdb.guidegen.repository;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 사실 목록 쓰기가 부르는 계약 함수 둘 — 명령 취소와 원천 사실 교정 적재, 각각 한 문장이다.
 *
 * <p>트랜잭션을 열지 않는다. 한 요청의 취소·적재 여럿이 부르는 쪽의 트랜잭션 하나에 묶여야 하나라도 실패하면 아무것도 남지 않는다. 거절 문면을 상태 코드로 옮기는 일도
 * 부르는 쪽이 한다 — 여기는 호출문만 안다.
 */
@Repository
public class FactCommandWriter {

  private final JdbcClient guideGenJdbcClient;

  public FactCommandWriter(@Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient) {
    this.guideGenJdbcClient = guideGenJdbcClient;
  }

  /** 열린 명령 하나를 취소한다 — 이미 취소된 명령이면 계약이 그대로 참을 돌려준다(멱등). */
  public void cancel(UUID commandId, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandId", commandId);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    guideGenJdbcClient
        .sql(ContractFunctionSql.CANCEL_REVIEW_COMMAND)
        .params(parameters)
        .query(Boolean.class)
        .single();
  }

  /** 원천 사실 교정 명령 하나를 적재한다 — 수리 지침은 싣지 않는다(값 교정 계열이라 계약이 거부한다). */
  public UUID enqueue(
      String targetKeyJson, String correctionJson, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", ContractFunctionSql.DELTA_CORRECT);
    parameters.put("targetKey", targetKeyJson);
    parameters.put("correction", correctionJson);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    parameters.put("instruction", null);
    return guideGenJdbcClient
        .sql(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND)
        .params(parameters)
        .query(UUID.class)
        .single();
  }
}
