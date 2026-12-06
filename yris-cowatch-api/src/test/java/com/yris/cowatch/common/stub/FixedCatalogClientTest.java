package com.yris.cowatch.common.stub;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.CatalogClientContractTest;

/** #57 — 가짜 작품 조회가 계약의 예시 값을 준다. 테스트는 {@link CatalogClientContractTest}에 있다. */
class FixedCatalogClientTest extends CatalogClientContractTest {

  private final FixedCatalogClient client = new FixedCatalogClient();

  @Override
  protected CatalogClient catalogClient() {
    return client;
  }
}
