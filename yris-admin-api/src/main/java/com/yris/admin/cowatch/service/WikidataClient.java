package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/**
 * Wikidata SPARQL — TMDB TV ID({@code wdt:P4983})·TMDB 영화 ID({@code wdt:P4947})와 짝인 넷플릭스 작품
 * ID({@code wdt:P1874})를 찾는다(SD-17·SD-32, ARCH §5.3).
 *
 * <p>종류마다 그 속성만 본다. TMDB 번호 12429는 TV 항목과 영화 항목에 함께 있어 종류 없이 붙이면 짝이 섞인다 — 그래서 쿼리를 종류별 블록의 {@code
 * UNION}으로 짜고 결과를 ({@code kind}, {@code tmdb})로 붙인다(SPEC §6.1). 값이 없는 종류의 블록은 뺀다.
 *
 * <p><strong>실패는 오류가 아니다.</strong> 짝은 참고값이라 Wikidata가 응답하지 않으면 빈 짝과 {@code FAILED}를 돌려주고 어드민이 주소를
 * 직접 넣는다(FR-2). 다만 요청 마감(45초)이 끊은 것이면 요청 전체가 504다.
 */
@Service
public class WikidataClient {

  private static final Logger LOG = LoggerFactory.getLogger(WikidataClient.class);

  /** 종류별 TMDB 속성 — TV {@code P4983}, 영화 {@code P4947}. */
  static final Map<TitleKind, String> TMDB_PROPERTY =
      Map.of(TitleKind.TV, "P4983", TitleKind.MOVIE, "P4947");

  /** 짝 조회 결과. {@code status}가 {@code FAILED}면 짝은 비어 있다. */
  public record NetflixPairs(Map<TmdbTitleKey, List<Long>> netflixIdsByTmdb, String status) {

    public static final String OK = "OK";
    public static final String FAILED = "FAILED";

    public List<Long> netflixIdsOf(TmdbTitleKey key) {
      return netflixIdsByTmdb.getOrDefault(key, List.of());
    }
  }

  private final RestClient wikidataRestClient;
  private final ProviderCallRunner runner;
  private final Duration timeout;

  public WikidataClient(
      @Qualifier("wikidataRestClient") RestClient wikidataRestClient,
      ProviderCallRunner runner,
      @Value("${yris.provider.wikidata.timeout:5s}") Duration timeout) {
    this.wikidataRestClient = wikidataRestClient;
    this.runner = runner;
    this.timeout = timeout;
  }

  /** (종류, TMDB 번호) 여럿을 한 번에 묻는다. 비어 있으면 부르지 않는다. */
  public NetflixPairs netflixIdsByTmdb(Collection<TmdbTitleKey> keys, CollectDeadline deadline) {
    Set<TmdbTitleKey> wanted = new LinkedHashSet<>(keys);
    if (wanted.isEmpty()) {
      return new NetflixPairs(Map.of(), NetflixPairs.OK);
    }
    String query = query(wanted);
    try {
      JsonNode body =
          runner.call(
              deadline,
              timeout,
              () -> {
                try {
                  return wikidataRestClient
                      .get()
                      .uri(
                          builder ->
                              builder
                                  .queryParam("format", "json")
                                  .queryParam("query", "{query}")
                                  .build(query))
                      .accept(MediaType.parseMediaType("application/sparql-results+json"))
                      .retrieve()
                      .body(JsonNode.class);
                } catch (RestClientException exception) {
                  throw new WikidataFailure(exception.getClass().getSimpleName());
                }
              },
              () -> new WikidataFailure("timeout"));
      return new NetflixPairs(parse(body, wanted), NetflixPairs.OK);
    } catch (WikidataFailure failure) {
      LOG.warn("Wikidata 짝 조회 실패 — 빈 짝으로 답한다. cause={}", failure.getMessage());
      return new NetflixPairs(Map.of(), NetflixPairs.FAILED);
    }
  }

  /**
   * 종류별 블록의 {@code UNION} — {@code SELECT ?kind ?tmdb ?nf WHERE { { VALUES ?tmdb {"209867"} ?i
   * wdt:P4983 ?tmdb . BIND("TV" AS ?kind) } UNION { … wdt:P4947 … BIND("MOVIE" AS ?kind) } ?i
   * wdt:P1874 ?nf }}. 값이 없는 종류의 블록은 뺀다(SPEC §6.1).
   */
  static String query(Collection<TmdbTitleKey> keys) {
    Map<TitleKind, Set<Long>> idsByKind = new EnumMap<>(TitleKind.class);
    for (TmdbTitleKey key : keys) {
      idsByKind.computeIfAbsent(key.kind(), kind -> new LinkedHashSet<>()).add(key.tmdbId());
    }
    String blocks =
        idsByKind.entrySet().stream()
            .map(
                entry ->
                    "{ VALUES ?tmdb {%s} ?i wdt:%s ?tmdb . BIND(\"%s\" AS ?kind) }"
                        .formatted(
                            entry.getValue().stream()
                                .map(id -> "\"" + id + "\"")
                                .collect(Collectors.joining(" ")),
                            TMDB_PROPERTY.get(entry.getKey()),
                            entry.getKey().name()))
            .collect(Collectors.joining(" UNION "));
    return "SELECT ?kind ?tmdb ?nf WHERE { %s ?i wdt:P1874 ?nf }".formatted(blocks);
  }

  /** 결과를 ({@code kind}, {@code tmdb})로 붙인다 — 묻지 않은 짝(모르는 종류·번호)은 버린다. */
  private static Map<TmdbTitleKey, List<Long>> parse(JsonNode body, Set<TmdbTitleKey> wanted) {
    if (body == null) {
      throw new WikidataFailure("empty body");
    }
    Map<TmdbTitleKey, Set<Long>> pairs = new LinkedHashMap<>();
    for (JsonNode binding : body.path("results").path("bindings")) {
      TitleKind kind = kind(binding.path("kind").path("value"));
      Long tmdb = number(binding.path("tmdb").path("value"));
      Long netflix = number(binding.path("nf").path("value"));
      if (kind == null || tmdb == null || netflix == null) {
        continue;
      }
      TmdbTitleKey key = new TmdbTitleKey(kind, tmdb);
      if (wanted.contains(key)) {
        pairs.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(netflix);
      }
    }
    Map<TmdbTitleKey, List<Long>> result = new LinkedHashMap<>();
    pairs.forEach((key, netflix) -> result.put(key, new ArrayList<>(netflix)));
    return result;
  }

  private static TitleKind kind(JsonNode node) {
    if (node == null || !node.isString()) {
      return null;
    }
    for (TitleKind kind : TitleKind.values()) {
      if (kind.name().equals(node.stringValue().trim())) {
        return kind;
      }
    }
    return null;
  }

  private static Long number(JsonNode node) {
    if (node == null || !node.isString()) {
      return null;
    }
    try {
      return Long.parseLong(node.stringValue().trim());
    } catch (NumberFormatException exception) {
      return null;
    }
  }

  /** 짝 조회 실패 — 이 클래스 밖으로 나가지 않고 {@code FAILED}로 접힌다. */
  private static final class WikidataFailure extends RuntimeException {
    private static final long serialVersionUID = 1L;

    WikidataFailure(String message) {
      super(message);
    }
  }
}
