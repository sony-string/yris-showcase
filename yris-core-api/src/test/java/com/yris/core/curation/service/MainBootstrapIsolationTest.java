package com.yris.core.curation.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 부트스트랩의 격리 수준이 명시돼 있는지.
 *
 * <p>이 단언이 필요한 이유는 <strong>실패가 조용하기 때문</strong>이다. 격리 수준을 지워도 부팅·조회·기존 테스트가 전부 통과한다 — 기본값(READ
 * COMMITTED)에서도 SQL은 정상 실행되고, 지금은 이어보기가 STUB이라 SELECT가 하나뿐이라 스냅샷이 갈릴 자리도 없다. 증상은 두 번째 조회가 붙은 뒤, 두
 * 조회 사이에 커밋이 끼는 밀리초 창에서만 난다.
 *
 * <p>그래서 "왜 REPEATABLE READ인가"를 문장이 아니라 <strong>깨지는 단언</strong>으로 남긴다. 값을 되돌릴 수는 있지만 그때는 이 테스트가 실패해
 * 근거를 다시 읽게 된다.
 */
class MainBootstrapIsolationTest {

  @Test
  @DisplayName("부트스트랩은 REPEATABLE READ로 읽는다 — 한 응답이 한 스냅샷이어야 한다")
  void bootstrapReadsAtRepeatableRead() {
    Transactional transactional = MainBootstrapService.class.getAnnotation(Transactional.class);

    assertThat(transactional)
        .as("MainBootstrapService에 @Transactional이 없다 — 두 조회가 트랜잭션 경계조차 공유하지 않는다")
        .isNotNull();
    assertThat(transactional.isolation())
        .as(
            """
            부트스트랩의 격리 수준이 REPEATABLE_READ가 아니다.
            기본값(READ COMMITTED)에서 스냅샷은 트랜잭션이 아니라 문장 단위로 잡히므로,
            섹션 메타와 이어보기가 서로 다른 시점을 본 채 한 응답에 실릴 수 있다 —
            그것을 막는 것이 이 서비스가 트랜잭션을 여는 이유다.
            """)
        .isEqualTo(Isolation.REPEATABLE_READ);
    assertThat(transactional.readOnly())
        .as("읽기 전용이 아니면 REPEATABLE READ에서 직렬화 실패를 고려해야 한다 — 이 서비스는 쓰지 않는다")
        .isTrue();
  }
}
