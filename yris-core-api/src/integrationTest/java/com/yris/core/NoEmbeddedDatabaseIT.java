package com.yris.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.testsupport.EmbeddedDatabaseDrivers;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 케이스 8 — 임베디드 DB 재유입 차단(장치 D)에 자동 보증을 붙인다.
 *
 * <p>소스셋마다 런타임 클래스패스가 따로 조립되므로 두 티어를 각각 검사한다. 단위 소스셋 대응분은 {@code NoEmbeddedDatabaseTest}.
 */
class NoEmbeddedDatabaseIT {

  @Test
  @DisplayName("integrationTest 런타임 클래스패스에 임베디드 DB 드라이버가 없다")
  void noEmbeddedDriverOnClasspath() {
    assertThat(EmbeddedDatabaseDrivers.presentOnClasspath())
        .as(
            """
            임베디드 DB 드라이버가 클래스패스에 올라왔다.
            build.gradle 의 configurations.configureEach exclude 가 지워졌거나 전이 의존으로 딸려왔다 —
            컨테이너를 못 받은 테스트가 부팅 실패 대신 인메모리 DB 위에서 조용히 초록으로 통과하게 된다(SD-5).
            """)
        .isEmpty();
  }
}
