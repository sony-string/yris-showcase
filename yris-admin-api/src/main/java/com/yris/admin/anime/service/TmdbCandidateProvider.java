package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * TMDB 조회 — TV 시리즈 후보 검색, 고른 시리즈의 한국어 이름, 등록된 시리즈의 포스터 목록.
 *
 * <p>AniList와 <strong>축이 다르다</strong>: AniList는 시즌별 목록이고 TMDB는 작품 단위 단일이다(스토리 결정 SD-9). 그래서 같은 작품이
 * 두 열에 다 나와도 합치지 않는다 — 합치면 «어느 시즌의 식별자인가»가 사라진다.
 *
 * <p>{@code episodeCount}가 항상 비는 것은 값이 없어서가 아니라 <strong>검색 결과에 그 필드가 없어서</strong>다. 회차 수를 채우려면 후보마다
 * 상세 조회를 한 번 더 해야 하고, 후보 목록 하나에 왕복이 수십 번 붙는다 — 비교에 필요한 값이 아니라 채우지 않는다.
 */
@Service
public class TmdbCandidateProvider {

  /**
   * 애니메이션 장르 코드.
   *
   * <p>TMDB는 애니메이션을 <strong>장르로</strong> 표시할 뿐 매체 종류로 나누지 않는다. 그래서 «실사인가»는 이 코드의 부재로만 판정된다.
   *
   * <p><strong>미검증 가정</strong>: 검색 결과에 {@code genre_ids}가 실린다는 것은 공개 API 문서 기준이고 실호출로 확인하지 못했다(토큰
   * 부재). 실리지 않으면 모든 후보가 실사로 표시되므로, 첫 실호출 때 이 지점을 먼저 본다(SPEC §7 작업 0).
   */
  private static final int ANIMATION_GENRE_ID = 16;

  /** 검색 결과가 시리즈 단위라 매체 종류가 늘 같다 — 공급자가 그 값을 주지 않아 이 경계가 채운다. */
  private static final String TV_FORMAT = "TV";

  private final RestClient tmdbRestClient;

  public TmdbCandidateProvider(@Qualifier("tmdbRestClient") RestClient tmdbRestClient) {
    this.tmdbRestClient = tmdbRestClient;
  }

  /**
   * @throws RuntimeException 호출 실패·인증 실패. 호출자가 그 블록만 {@code failed}로 접는다
   */
  public List<Candidate> search(String searchTerm) {
    JsonNode response =
        tmdbRestClient
            .get()
            .uri(
                uriBuilder ->
                    uriBuilder
                        .path("/3/search/tv")
                        .queryParam("query", searchTerm)
                        .queryParam("language", "ko-KR")
                        .build())
            .retrieve()
            .body(JsonNode.class);

    if (response == null) {
      throw new IllegalStateException("TMDB가 빈 응답을 돌려줬다");
    }

    List<Candidate> candidates = new ArrayList<>();
    for (JsonNode series : response.path("results")) {
      candidates.add(
          new Candidate(
              series.path("id").asLong(),
              textOrNull(series.path("name")),
              yearOf(series.path("first_air_date")),
              TV_FORMAT,
              null,
              !hasAnimationGenre(series),
              null));
    }
    return candidates;
  }

  /**
   * 시리즈 포스터 목록 — {@code tv/{id}}를 {@code language=ko-KR}·{@code append_to_response=images}·{@code
   * include_image_language=null}로 한 번 부른다. 거르기·순서는 부르는 쪽이 한다(TMDB 쪽 거르기에 기대지 않는다 —
   * SPEC-FDH-135-cover §2).
   *
   * @throws RuntimeException 호출 실패·404 포함. 호출자가 {@code tmdb-unavailable}로 접는다
   */
  public Posters fetchPosters(long tmdbSeriesId) {
    JsonNode body =
        tmdbRestClient
            .get()
            .uri(
                uriBuilder ->
                    uriBuilder
                        .path("/3/tv/{id}")
                        .queryParam("language", "ko-KR")
                        .queryParam("append_to_response", "images")
                        .queryParam("include_image_language", "null")
                        .build(tmdbSeriesId))
            .retrieve()
            .body(JsonNode.class);

    if (body == null) {
      throw new IllegalStateException("TMDB가 빈 응답을 돌려줬다");
    }

    List<PosterImage> images = new ArrayList<>();
    for (JsonNode image : body.path("images").path("posters")) {
      String filePath = textOrNull(image.path("file_path"));
      if (filePath == null) {
        continue;
      }
      images.add(
          new PosterImage(
              filePath,
              image.path("width").asInt(0),
              image.path("height").asInt(0),
              textOrNull(image.path("iso_639_1"))));
    }
    return new Posters(textOrNull(body.path("poster_path")), List.copyOf(images));
  }

  /**
   * 시리즈 한국어 이름 — {@code tv/{id}}를 {@code ko-KR}·{@code en-US}로 두 번 부른다(파이프라인 작품 메타 수집과 같은 두 요청).
   *
   * <p>TMDB는 한국어 번역이 없으면 원 언어 이름으로 채워 준다. 그래서 <strong>한국어가 비었거나 영어 이름과 같으면 {@code null}</strong>이다
   * — 파이프라인 수집 규칙과 같다(스토리 결정 SD-16).
   *
   * <p>파이프라인과 달리 <strong>두 요청 중 하나라도 실패하면 전체를 실패</strong>로 올린다. 여기서 불러온 값은 곧바로 사람이 넣은 값으로 저장되므로,
   * 영어와 대조하지 못한 이름(미번역 작품의 다른 언어 이름일 수 있다)을 한국어 칸에 넣지 않는다.
   *
   * @return 한국어 이름, 미번역이면 {@code null}
   * @throws RuntimeException 두 요청 중 하나라도 실패(404 포함). 호출자가 그 블록만 {@code failed}로 접는다
   */
  public String fetchKoreanTitle(long tmdbSeriesId) {
    String korean = seriesName(tmdbSeriesId, "ko-KR");
    String english = seriesName(tmdbSeriesId, "en-US");
    if (korean == null || korean.equals(english)) {
      return null;
    }
    return korean;
  }

  /** 시리즈 이름 한 언어 — 보이지 않는 서식 문자를 떼고 앞뒤 공백을 걷는다. 비면 {@code null}. */
  private String seriesName(long tmdbSeriesId, String language) {
    JsonNode body =
        tmdbRestClient
            .get()
            .uri(
                uriBuilder ->
                    uriBuilder
                        .path("/3/tv/{id}")
                        .queryParam("language", language)
                        .build(tmdbSeriesId))
            .retrieve()
            .body(JsonNode.class);
    if (body == null) {
      throw new IllegalStateException("TMDB가 빈 응답을 돌려줬다");
    }
    String name = textOrNull(body.path("name"));
    if (name == null) {
      return null;
    }
    String cleaned = stripInvisible(name).strip();
    return cleaned.isEmpty() ? null : cleaned;
  }

  /**
   * 유니코드 서식 문자(폭 없는 공백·결합 제어·BOM·방향 표식)를 뗀다 — 파이프라인 수집의 정리 범위({@code Cf} 범주)와 같다.
   *
   * <p>같은 범위를 떼야 «영어와 같다» 판정이 파이프라인과 갈리지 않는다.
   */
  private static String stripInvisible(String value) {
    StringBuilder cleaned = new StringBuilder(value.length());
    value
        .codePoints()
        .filter(codePoint -> Character.getType(codePoint) != Character.FORMAT)
        .forEach(cleaned::appendCodePoint);
    return cleaned.toString();
  }

  /**
   * 시리즈 포스터 목록 — 대표 포스터 경로와 TMDB가 준 순서 그대로의 포스터.
   *
   * @param posterPath 대표 포스터 {@code file_path}. 없으면 {@code null}
   */
  public record Posters(String posterPath, List<PosterImage> images) {}

  /**
   * @param language {@code iso_639_1}. 언어 표기가 없는 포스터면 {@code null}
   */
  public record PosterImage(String filePath, int width, int height, String language) {}

  /** {@code YYYY-MM-DD} 중 연도만 쓴다. 값이 비거나 형식이 어긋나면 채우지 않는다 — 표기는 화면이 정한다. */
  private static Integer yearOf(JsonNode firstAirDate) {
    String value = textOrNull(firstAirDate);
    if (value == null || value.length() < 4) {
      return null;
    }
    try {
      return Integer.valueOf(value.substring(0, 4));
    } catch (NumberFormatException exception) {
      return null;
    }
  }

  private static boolean hasAnimationGenre(JsonNode series) {
    for (JsonNode genreId : series.path("genre_ids")) {
      if (genreId.asInt() == ANIMATION_GENRE_ID) {
        return true;
      }
    }
    return false;
  }

  private static String textOrNull(JsonNode node) {
    return node.isTextual() ? node.stringValue() : null;
  }
}
