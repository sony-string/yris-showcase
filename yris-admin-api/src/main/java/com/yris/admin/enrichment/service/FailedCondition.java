package com.yris.admin.enrichment.service;

import java.util.Arrays;
import java.util.Optional;

/**
 * 미통과 조건 좁히기의 어휘 — 수용 조건 5종의 슬러그.
 *
 * <p>각 값은 <strong>대응 조건이 거짓인 행만</strong> 남긴다. 여러 조건의 결합(AND/OR)을 두지 않는다 — 요구가 「비슷한 유형을 몰아 보기」라 한
 * 축이면 성립하고, 결합 규칙을 지금 정하면 쓰이지 않는 의미를 계약에 박게 된다.
 *
 * <p>슬러그는 계약 조건 컬럼에서 접두를 뗀 kebab-case이며, URL 네이밍 규약·오류 슬러그 표기와 같은 결이다.
 *
 * <p><strong>이 enum이 어휘의 정본이다.</strong> 좁히기 SQL의 리터럴이 여기와 갈리면 필터가 400이 아니라 조용히 0건을 내고, 어드민에게는 「그
 * 조건에 걸린 후보가 없다」와 구분되지 않는다. 다섯 값을 전량 도는 테스트가 그 실패의 유일한 방벽이다.
 */
public enum FailedCondition {

  /** ① 자막 줄 인용이 기계적으로 검증되지 않았다. */
  LINE_CITE("line-cite"),

  /** ② 신뢰도가 판정 당시 임계값에 못 미쳤다. */
  CONFIDENCE("confidence"),

  /** ③ 경계 이후 내용이 새어 들었다는 표시가 있었다. */
  NO_FORWARD_BLEED("no-forward-bleed"),

  /** ④ 자동 검증 하네스의 본문 추가 검사를 통과하지 못했다. */
  HARNESS("harness"),

  /** ⑤ 이 후보가 새로운 인물·용어를 만들어 냈다. */
  NO_NEW_ENTITY("no-new-entity");

  private final String slug;

  FailedCondition(String slug) {
    this.slug = slug;
  }

  /** 쿼리 파라미터로 오가는 값이자 좁히기 SQL이 비교하는 값. */
  public String slug() {
    return slug;
  }

  /** 슬러그를 읽는다. 표에 없는 값은 비어 있음이고, 부르는 쪽이 그것을 형식 위반으로 옮긴다. */
  public static Optional<FailedCondition> fromSlug(String raw) {
    return Arrays.stream(values()).filter(condition -> condition.slug.equals(raw)).findFirst();
  }
}
