package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository;
import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.catalog.service.CowatchCatalogService;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/**
 * #59 기본 쪽 — 기본 프로파일의 작품 조회 빈 구성. {@code stub} 쪽은 {@link CatalogStubProfileIntegrationTest}가 본다. 표시
 * 이름의 {@code #n}은 {@code yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표 번호다.
 */
@CatalogIntegrationTest
class CatalogDefaultProfileIntegrationTest {

  @Autowired ApplicationContext context;

  @Test
  @DisplayName("#59 — 기본 프로파일의 CatalogClient 빈은 실제 구현 하나이고 가짜·시더가 없다")
  void defaultBeans() {
    assertThat(context.getBeansOfType(CatalogClient.class).values())
        .singleElement()
        .isInstanceOf(CowatchCatalogService.class);
    assertThat(context.getBeanNamesForType(FixedCatalogClient.class)).isEmpty();
    assertThat(context.getBeanNamesForType(CatalogStubSeeder.class)).isEmpty();
    assertThat(context.getBeanNamesForType(CatalogStubSeedRepository.class)).isEmpty();
  }
}
