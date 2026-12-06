package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.catalog.service.CatalogStubSeeder;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code stub} 프로파일 그대로 — 작품 조회는 가짜 하나이고, 시드가 목록·검색이 상세와 같은 값을 내게 한다. 표시 이름의 {@code #n}은 SPEC 케이스 표
 * 번호다({@code yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md}).
 *
 * <p>기본 프로파일 쪽 빈 구성(#59)은 {@link CatalogDefaultProfileIntegrationTest}가 본다.
 */
@PostgresSpringBootTest
@ActiveProfiles("stub")
@AutoConfigureMockMvc
class CatalogStubProfileIntegrationTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Autowired ApplicationContext context;
  @Autowired MockMvcTester mvc;
  @Autowired JdbcClient jdbc;
  @Autowired CatalogStubSeeder seeder;

  @BeforeEach
  void seedFromEmpty() {
    new CatalogRows(jdbc).clear();
    seeder.seed();
  }

  @AfterEach
  void clear() {
    new CatalogRows(jdbc).clear();
  }

  @Test
  @DisplayName("#59 — stub의 CatalogClient 빈은 가짜 하나이고 시더가 있다")
  void stubBeans() {
    Map<String, CatalogClient> clients = context.getBeansOfType(CatalogClient.class);

    assertThat(clients.values()).singleElement().isInstanceOf(FixedCatalogClient.class);
    assertThat(context.getBeansOfType(CatalogStubSeeder.class)).hasSize(1);
  }

  @Test
  @DisplayName("#61 — 시드 뒤 목록은 A1·A2 2건이다")
  void listsSeededTitles() {
    JsonNode body = get("/v1/cowatch/titles");

    assertThat(ids(body)).containsExactlyInAnyOrder(17L, 23L);
    assertThat(body.get("total").asInt()).isEqualTo(2);
  }

  @Test
  @DisplayName("#61 — 한국어·영어 검색어 모두 A1만 찾는다")
  void searchesSeededTitles() {
    assertThat(ids(get("/v1/cowatch/titles?query={q}", "진격"))).containsExactly(17L);
    assertThat(ids(get("/v1/cowatch/titles?query={q}", "attack"))).containsExactly(17L);
  }

  @Test
  @DisplayName("#61 — 상세 17은 A1 본문(포스터 키 둘 다 없음)이고 목록 항목 값이 상세와 같다")
  void detailMatchesList() {
    JsonNode detail = get("/v1/cowatch/titles/17");

    assertThat(detail.get("coverAssetKey")).isNull();
    assertThat(detail.get("bannerAssetKey")).isNull();
    assertThat(detail.get("title").get("ko").asString()).isEqualTo("진격의 거인");
    assertThat(detail.get("seasons").get(0).get("episodes")).hasSize(12);

    for (JsonNode item : get("/v1/cowatch/titles").get("items")) {
      JsonNode itemDetail = get("/v1/cowatch/titles/{id}", item.get("cowatchTitleId").asLong());
      assertThat(item.get("animeId")).isEqualTo(itemDetail.get("animeId"));
      assertThat(item.get("title")).isEqualTo(itemDetail.get("title"));
    }
  }

  @Test
  @DisplayName("#61 — 시더를 한 번 더 돌려도 행 수가 그대로이고 오류가 없다")
  void seedIsIdempotent() {
    List<Long> before = counts();

    seeder.seed();

    assertThat(counts()).isEqualTo(before).containsExactly(2L, 2L, 15L);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 72·#66 — stub 시드와 초기화 뒤 A1 TVING·쿠팡플레이 링크 12개씩, OTT 작품 행 4개(NETFLIX 17·23, TVING 1017,"
          + " COUPANG_PLAY 2017), 고정 방 R1~R3은 NETFLIX다")
  void seedsTvingLinks() {
    assertThat(mvc.post().uri("/stub/reset")).hasStatusOk();

    assertThat(
            jdbc.sql(
                    """
                    SELECT l.video_id FROM cowatch_episode_link l
                      JOIN cowatch_episode e ON e.id = l.cowatch_episode_id
                     WHERE e.cowatch_title_id = 17 AND l.provider = 'TVING'
                     ORDER BY e.id
                    """)
                .query(String.class)
                .list())
        .hasSize(12)
        .startsWith("E003278306")
        .endsWith("E003278317");
    assertThat(
            jdbc.sql(
                    """
                    SELECT l.video_id || '|' || l.ott_title_ref || '|' || l.runtime_sec
                      FROM cowatch_episode_link l
                      JOIN cowatch_episode e ON e.id = l.cowatch_episode_id
                     WHERE e.cowatch_title_id = 17 AND l.provider = 'COUPANG_PLAY'
                     ORDER BY e.id
                    """)
                .query(String.class)
                .list())
        .hasSize(12)
        .startsWith("21d1ec6a-7c50-402e-acda-8bf722bf65af|2017|1440")
        .endsWith("c0c0a000-0000-4000-8000-000000000012|2017|1440");
    assertThat(
            jdbc.sql(
                    """
                    SELECT format('%s|%s|%s|%s|%s|%s', id, cowatch_title_id, provider, external_id,
                                  coalesce(version, '-'), coalesce(bundle_code, '-'))
                      FROM cowatch_ott_title ORDER BY id
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "17|17|NETFLIX|-17|-|-",
            "23|23|NETFLIX|-23|-|-",
            "1017|17|TVING|P001336142|SUB|T100003269",
            "2017|17|COUPANG_PLAY|84b84af0-277f-4e7f-b936-11c5825c005d|-|-");
    assertThat(
            jdbc.sql(
                    """
                    SELECT provider FROM room
                     WHERE room_uid IN ('00000000-0000-7000-8000-000000000101',
                                        '00000000-0000-7000-8000-000000000102',
                                        '00000000-0000-7000-8000-000000000103')
                    """)
                .query(String.class)
                .list())
        .containsExactly("NETFLIX", "NETFLIX", "NETFLIX");
    JsonNode a1 = get("/v1/cowatch/titles/17");
    assertThat(
            a1.get("seasons")
                .get(0)
                .get("episodes")
                .valueStream()
                .map(episode -> episode.get("links").get(1).get("videoId").asString()))
        .hasSize(12)
        .first()
        .isEqualTo("E003278306");
  }

  private List<Long> counts() {
    return List.of(
        count("cowatch_title"), count("cowatch_netflix_title"), count("cowatch_episode"));
  }

  private long count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
  }

  private JsonNode get(String uri, Object... uriVariables) {
    MvcTestResult result = mvc.get().uri(uri, uriVariables).exchange();
    assertThat(result).hasStatusOk();
    return JSON.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  private static List<Long> ids(JsonNode body) {
    return body.get("items")
        .valueStream()
        .map(item -> item.get("cowatchTitleId").asLong())
        .toList();
  }
}
