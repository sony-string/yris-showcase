package com.yris.admin.enrichment.service;

import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import java.util.Arrays;
import java.util.Optional;

/**
 * 판정 축의 값 어휘 — 「무엇을 요청했나」와 「무엇이 걸려 있나」가 같은 말을 쓴다.
 *
 * <p>요청 본문의 판정값과 응답 카드의 판정 축이 같은 어휘인 것은 둘이 같은 축이기 때문이다. 값이 갈리면 화면이 둘을 매핑해야 하고, 그 매핑표는 어디에도 소유자가 없다.
 *
 * <p><strong>계약 슬러그를 그대로 내보내지 않는다.</strong> 화면 어휘와 계약 유형 슬러그의 대응을 여기 한 자리에 두어, 계약이 유형을 개명해도 고칠 곳이
 * {@code crossdb} 안의 상수와 이 표뿐이다.
 */
public enum Decision {

  /** 승격 — 자동 통과선을 못 넘었지만 사람이 보기에 맞는 사실이다. */
  PROMOTE("promote", ContractFunctionSql.ENRICH_PROMOTE),

  /** 반려 — 후보를 기각한다. 이 갈래만 사유가 관문이다. */
  REJECT("reject", ContractFunctionSql.ENRICH_REJECT);

  /**
   * 그 후보에 걸린 판정이 없다.
   *
   * <p>enum 상수가 아니라 문자열인 것은 이 값이 <strong>적재할 수 없는 값</strong>이기 때문이다. 상수로 두면 요청 본문의 판정값으로도 통과할 수 있게
   * 되고, 「아무것도 하지 않는 적재」라는 뜻 없는 조작이 생긴다.
   */
  public static final String NONE = "none";

  private final String value;
  private final String commandType;

  Decision(String value, String commandType) {
    this.value = value;
    this.commandType = commandType;
  }

  /** 화면·응답이 쓰는 값. */
  public String value() {
    return value;
  }

  /** 계약 명령 유형 슬러그 — 적재가 계약에 넘기는 값이다. */
  public String commandType() {
    return commandType;
  }

  /** 요청 본문의 판정값을 읽는다. 어휘 밖 값과 누락은 둘 다 비어 있음이다. */
  public static Optional<Decision> fromValue(String raw) {
    return Arrays.stream(values()).filter(decision -> decision.value.equals(raw)).findFirst();
  }

  /**
   * 계약 명령 유형을 판정 축의 값으로 옮긴다.
   *
   * <p>모르는 유형이 오면 {@link #NONE}이다 — 이 조회의 모수가 두 유형뿐이라 그 자리는 성립하지 않지만, 계약이 유형을 늘렸을 때 목록이 통째로 터지는 쪽보다
   * 「판정 없음」으로 서는 쪽이 낫다.
   */
  public static String axisOf(String commandType) {
    return Arrays.stream(values())
        .filter(decision -> decision.commandType.equals(commandType))
        .findFirst()
        .map(Decision::value)
        .orElse(NONE);
  }
}
