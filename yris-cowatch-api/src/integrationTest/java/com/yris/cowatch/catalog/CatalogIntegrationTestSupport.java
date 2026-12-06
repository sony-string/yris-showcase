package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.CatalogClient;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 작품 조회 통합 테스트 공통 — 작품 표를 비운 뒤 행을 직접 넣고 REST와 {@link CatalogClient}(실제 구현)로 읽는다.
 *
 * <p>표시 이름의 {@code #n}은 {@code yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스
 * 표 번호다.
 */
@CatalogIntegrationTest
abstract class CatalogIntegrationTestSupport {

  static final JsonMapper JSON = JsonMapper.builder().build();

  @Autowired MockMvcTester mvc;
  @Autowired JdbcClient jdbc;

  /** 실제 구현 — 기본 프로파일의 유일한 {@link CatalogClient} 빈이다. */
  @Autowired CatalogClient catalogClient;

  CatalogRows rows;

  @BeforeEach
  void clearCatalogBefore() {
    rows = new CatalogRows(jdbc);
    rows.clear();
  }

  @AfterEach
  void clearCatalogAfter() {
    rows.clear();
  }

  /** GET 한 번 — 200을 단언하고 본문을 돌려준다. */
  JsonNode getOk(String uri, Object... uriVariables) {
    MvcTestResult result = mvc.get().uri(uri, uriVariables).exchange();
    assertThat(result).hasStatusOk();
    return body(result);
  }

  static JsonNode body(MvcTestResult result) {
    return JSON.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }
}
