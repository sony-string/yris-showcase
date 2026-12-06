package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.yris.admin.cowatch.service.WikidataClient.NetflixPairs;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Wikidata 짝 조회 — TMDB (종류, 번호) 여럿을 한 번에 묻고, 실패는 오류가 아니라 빈 짝과 {@code FAILED}다(SPEC §4 케이스
 * 15·43·175, SD-17·SD-32).
 */
class WikidataClientTest {

  private MockRestServiceServer wikidata;
  private WikidataClient client;
  private ExecutorService executor;

  @BeforeEach
  void setUp() {
    RestClient.Builder builder =
        RestClient.builder()
            .baseUrl("https://query.wikidata.org/sparql")
            .defaultHeader("User-Agent", "yris-admin/1.0 (test)");
    wikidata = MockRestServiceServer.bindTo(builder).build();
    executor = Executors.newVirtualThreadPerTaskExecutor();
    client =
        new WikidataClient(
            builder.build(), new ProviderCallRunner(executor), Duration.ofSeconds(5));
  }

  @AfterEach
  void tearDown() {
    executor.close();
  }

  @Test
  @DisplayName("케이스 43 — 프리렌은 [81726714] OK, 전생 귀족은 짝이 없어 [] OK — 한 번에 묻는다")
  void pairsTmdbWithNetflix() {
    wikidata
        .expect(
            requestTo(
                allOf(
                    containsString("format=json"),
                    containsString("P4983"),
                    containsString("209867"),
                    containsString("237150"))))
        .andExpect(header("User-Agent", "yris-admin/1.0 (test)"))
        .andRespond(
            withSuccess(
                """
                {"results":{"bindings":[
                  {"kind":{"value":"TV"},"tmdb":{"value":"209867"},"nf":{"value":"81726714"}},
                  {"kind":{"value":"TV"},"tmdb":{"value":"209867"},"nf":{"value":"81726714"}},
                  {"kind":{"value":"TV"},"tmdb":{"value":"1"},"nf":{"value":"not-a-number"}}]}}
                """,
                MediaType.APPLICATION_JSON));

    NetflixPairs pairs =
        client.netflixIdsByTmdb(
            List.of(TmdbTitleKey.tv(209_867L), TmdbTitleKey.tv(237_150L)), deadline());

    wikidata.verify();
    assertThat(pairs.status()).isEqualTo("OK");
    assertThat(pairs.netflixIdsOf(TmdbTitleKey.tv(209_867L))).containsExactly(81_726_714L);
    assertThat(pairs.netflixIdsOf(TmdbTitleKey.tv(237_150L))).isEmpty();
  }

  @Test
  @DisplayName(
      "케이스 175 — TV 12429·영화 12429: 쿼리에 P4983(TV 값)·P4947(영화 값) 블록이 따로, 짝은 (kind, tmdb)로 붙어 영화에만 [70106454]")
  void pairsByKind() {
    wikidata
        .expect(
            requestTo(
                allOf(
                    containsString("P4983"),
                    containsString("P4947"),
                    containsString("UNION"),
                    containsString("12429"))))
        .andRespond(
            withSuccess(
                """
                {"results":{"bindings":[
                  {"kind":{"value":"MOVIE"},"tmdb":{"value":"12429"},"nf":{"value":"70106454"}},
                  {"kind":{"value":"DOCUMENTARY"},"tmdb":{"value":"12429"},"nf":{"value":"1"}}]}}
                """,
                MediaType.APPLICATION_JSON));

    NetflixPairs pairs =
        client.netflixIdsByTmdb(
            List.of(TmdbTitleKey.tv(12_429L), TmdbTitleKey.movie(12_429L)), deadline());

    wikidata.verify();
    assertThat(pairs.netflixIdsOf(TmdbTitleKey.movie(12_429L))).containsExactly(70_106_454L);
    assertThat(pairs.netflixIdsOf(TmdbTitleKey.tv(12_429L))).isEmpty();
  }

  @Test
  @DisplayName("케이스 175 — 쿼리 모양: 종류마다 그 속성의 VALUES 블록, 값이 없는 종류의 블록은 뺀다(SPEC §6.1)")
  void buildsQueryPerKind() {
    assertThat(
            WikidataClient.query(List.of(TmdbTitleKey.tv(209_867L), TmdbTitleKey.movie(12_429L))))
        .isEqualTo(
            "SELECT ?kind ?tmdb ?nf WHERE { { VALUES ?tmdb {\"209867\"} ?i wdt:P4983 ?tmdb ."
                + " BIND(\"TV\" AS ?kind) } UNION { VALUES ?tmdb {\"12429\"} ?i wdt:P4947 ?tmdb ."
                + " BIND(\"MOVIE\" AS ?kind) } ?i wdt:P1874 ?nf }");
    assertThat(WikidataClient.query(List.of(TmdbTitleKey.movie(12_429L))))
        .isEqualTo(
            "SELECT ?kind ?tmdb ?nf WHERE { { VALUES ?tmdb {\"12429\"} ?i wdt:P4947 ?tmdb ."
                + " BIND(\"MOVIE\" AS ?kind) } ?i wdt:P1874 ?nf }");
  }

  @Test
  @DisplayName("케이스 15·43 — Wikidata 5xx면 짝 []와 FAILED(예외 아님)")
  void foldsFailure() {
    wikidata.expect(requestTo(containsString("format=json"))).andRespond(withServerError());

    NetflixPairs pairs = client.netflixIdsByTmdb(List.of(TmdbTitleKey.tv(209_867L)), deadline());

    assertThat(pairs.status()).isEqualTo("FAILED");
    assertThat(pairs.netflixIdsOf(TmdbTitleKey.tv(209_867L))).isEmpty();
  }

  @Test
  @DisplayName("물을 TMDB ID가 없으면 부르지 않는다")
  void skipsEmptyQuery() {
    assertThat(client.netflixIdsByTmdb(List.of(), deadline()).status()).isEqualTo("OK");
    wikidata.verify();
  }

  private static CollectDeadline deadline() {
    return CollectDeadline.startingNow(Clock.systemUTC());
  }
}
