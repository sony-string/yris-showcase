package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * AniList 후보 조회 — GraphQL 한 번으로 후보 필드 재료가 전부 온다.
 *
 * <p><strong>GraphQL은 오류도 성공 상태코드로 준다.</strong> 그래서 상태코드만 보면 «후보 0건»과 «질의가 깨졌다»가 구분되지 않는다 — 응답에
 * {@code errors} 키가 있으면 그것을 실패로 올린다. 이 승격이 없으면 질의 오타가 조용히 «후보 없음»으로 그려진다.
 *
 * <p><strong>후보는 전부 실사가 아니다.</strong> 질의가 {@code type: ANIME}으로 고정돼 있어 실사가 섞이지 않는다 — 장르를 따로 보지 않는
 * 것은 판정을 생략한 것이 아니라 질의가 이미 판정한 것이다.
 *
 * <p>검색어를 그대로 보낸다. 한국어로는 후보가 나오지 않지만(실측 — {@code 원피스} 0건, {@code One Piece}·{@code ワンピース} 정상) 서버가
 * 번역이나 2차 질의로 메우지 않는다. 무엇으로 찾았는지가 사람에게 보여야 한다.
 */
@Service
public class AnilistCandidateProvider {

  /**
   * 후보 필드 재료를 한 번에 가져오는 질의.
   *
   * <p>{@code sort: SEARCH_MATCH}는 검색어 일치도 순이다 — 인기순으로 두면 검색어와 덜 맞는 유명작이 위로 올라와 사람이 고르기 어려워진다.
   */
  private static final String SEARCH_QUERY =
      """
      query($searchTerm: String) {
        Page(page: 1) {
          media(search: $searchTerm, type: ANIME, sort: SEARCH_MATCH) {
            id
            title { romaji native }
            format
            episodes
            startDate { year }
          }
        }
      }
      """;

  /**
   * 고른 항목 하나의 영어 제목 — 파이프라인 작품 제목 질의의 영어 필드와 같은 값이다.
   *
   * <p>같은 값을 써야 사람이 손대지 않은 제목은 나중 잡의 수집값과 갈리지 않는다(스토리 결정 SD-16).
   */
  private static final String TITLE_QUERY =
      """
      query($id: Int) {
        Media(id: $id, type: ANIME) {
          title { english }
        }
      }
      """;

  private final RestClient anilistRestClient;

  public AnilistCandidateProvider(@Qualifier("anilistRestClient") RestClient anilistRestClient) {
    this.anilistRestClient = anilistRestClient;
  }

  /**
   * @throws RuntimeException 호출 실패·GraphQL 오류. 호출자가 그 블록만 {@code failed}로 접는다
   */
  public List<Candidate> search(String searchTerm) {
    JsonNode response =
        anilistRestClient
            .post()
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("query", SEARCH_QUERY, "variables", Map.of("searchTerm", searchTerm)))
            .retrieve()
            .body(JsonNode.class);

    if (response == null || response.has("errors")) {
      throw new IllegalStateException("AniList가 오류를 돌려줬다: %s".formatted(response));
    }

    List<Candidate> candidates = new ArrayList<>();
    for (JsonNode media : response.path("data").path("Page").path("media")) {
      candidates.add(
          new Candidate(
              media.path("id").asLong(),
              title(media),
              intOrNull(media.path("startDate").path("year")),
              textOrNull(media.path("format")),
              intOrNull(media.path("episodes")),
              false,
              null));
    }
    return candidates;
  }

  /**
   * 고른 AniList 항목의 영어 제목.
   *
   * <p>없는 식별자도 GraphQL은 성공 상태코드에 {@code errors}로 답한다 — 후보 검색과 같은 이유로 그것을 실패로 올린다.
   *
   * @return 영어 제목. AniList에 영어 제목이 없으면 {@code null}
   * @throws RuntimeException 호출 실패·GraphQL 오류(없는 식별자 포함). 호출자가 그 블록만 {@code failed}로 접는다
   */
  public String fetchEnglishTitle(int mediaId) {
    JsonNode response =
        anilistRestClient
            .post()
            .contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("query", TITLE_QUERY, "variables", Map.of("id", mediaId)))
            .retrieve()
            .body(JsonNode.class);

    if (response == null || response.has("errors")) {
      throw new IllegalStateException("AniList가 오류를 돌려줬다: %s".formatted(response));
    }
    String english = textOrNull(response.path("data").path("Media").path("title").path("english"));
    return english == null || english.isBlank() ? null : english.strip();
  }

  /** 로마자 표기가 없으면 원어 표기를 쓴다 — 둘 다 비교용 표시일 뿐 저장하지 않는다. */
  private static String title(JsonNode media) {
    String romaji = textOrNull(media.path("title").path("romaji"));
    return romaji != null ? romaji : textOrNull(media.path("title").path("native"));
  }

  /** 비는 값을 {@code 0}·빈 문자열로 바꾸지 않는다 — «0화»와 «회차 수를 모른다»는 다른 사실이다. */
  private static Integer intOrNull(JsonNode node) {
    return node.isIntegralNumber() ? node.intValue() : null;
  }

  private static String textOrNull(JsonNode node) {
    return node.isTextual() ? node.stringValue() : null;
  }
}
