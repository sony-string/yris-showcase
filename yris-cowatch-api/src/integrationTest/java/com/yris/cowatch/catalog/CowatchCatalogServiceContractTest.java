package com.yris.cowatch.catalog;

import com.yris.cowatch.catalog.repository.CatalogStubSeedRepository;
import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.catalog.service.CowatchCatalogService;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.CatalogClientContractTest;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * #58 — 실제 구현이 가짜와 같은 계약 테스트를 통과한다. 행은 {@code stub} 기동 시드와 같은 코드({@link CatalogStubSeeder})로 넣는다.
 *
 * <p>기본 프로파일에는 시더 빈이 없으므로 같은 클래스를 직접 만들어 부른다. 상속한 테스트의 표시 이름에 케이스 번호가 있다.
 */
@CatalogIntegrationTest
class CowatchCatalogServiceContractTest extends CatalogClientContractTest {

  @Autowired CowatchCatalogService cowatchCatalogService;
  @Autowired JdbcClient jdbc;

  @BeforeEach
  void seedFromFake() {
    new CatalogRows(jdbc).clear();
    new CatalogStubSeeder(new FixedCatalogClient(), new CatalogStubSeedRepository(jdbc)).seed();
  }

  @AfterEach
  void clear() {
    new CatalogRows(jdbc).clear();
  }

  @Override
  protected CatalogClient catalogClient() {
    return cowatchCatalogService;
  }
}
