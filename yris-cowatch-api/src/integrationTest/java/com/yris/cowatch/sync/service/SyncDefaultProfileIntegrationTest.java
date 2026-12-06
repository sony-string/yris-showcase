package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** 기본 프로파일의 상태 제공 빈(SPEC §4 #106). {@code stub} 쪽은 {@link SyncStubProfileIntegrationTest}가 본다. */
@PostgresSpringBootTest
class SyncDefaultProfileIntegrationTest {

  @Autowired ApplicationContext context;

  @Test
  @DisplayName("#106 기본 프로파일의 SyncStateProvider 빈은 RedisSyncStateProvider 하나다")
  void singleProvider() {
    assertThat(context.getBeansOfType(SyncStateProvider.class).values())
        .singleElement()
        .isInstanceOf(RedisSyncStateProvider.class);
  }
}
