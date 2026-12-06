package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LocalSessionRegistryTest {

  @Test
  @DisplayName("instanceId는 cw-와 소문자 16진 12자이고, 기동(새 등록부)마다 새 값이다")
  void instanceIdChangesPerStart() {
    String first = new LocalSessionRegistry().instanceId();
    String second = new LocalSessionRegistry().instanceId();

    assertThat(first).matches("^cw-[0-9a-f]{12}$");
    assertThat(second).matches("^cw-[0-9a-f]{12}$").isNotEqualTo(first);
  }
}
