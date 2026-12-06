package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;

/**
 * TMDB 호출 — TV·영화 검색·ID 조회·회차 뼈대·배경 목록(ARCH §5.3, SPEC §6.1).
 *
 * <p>기존 {@code tmdbRestClient}(토큰·2.5초)를 그대로 쓴다. 회차는 {@code tv/{id}}에 {@code append_to_response}로
 * 시즌을 20개씩 붙여 받는다(SD-19) — 시즌마다 따로 부르지 않는다. 첫 한국어 요청은 시즌 목록을 모르므로 1~20을 붙여 보내고, 목록에 있는데 못 받은 시즌만 다음
 * 요청에 붙인다. 영어는 목록을 알고 부른다. 시즌 0(특별편)은 부르지 않고 목록의 회차 수만 센다.
 *
 * <p>영화({@code movie/{id}})는 ko-KR·en-US 각 한 번으로 회차 하나(시즌 1·1화)인 {@link Show}를 만든다 — 병합(§5.2)은 TV와
 * 같은 {@link TmdbMerge}를 그대로 쓴다(SD-32). 배경 목록(#27)은 {@code {tv|movie}/{id}}에 {@code images}를 붙여 한 번
 * 부르고 받은 그대로 돌려준다 — 거르기·순서는 흐름이 한다(LD-12).
 *
 * <p>에피소드 그룹(SD-35)은 목록 {@code tv/{id}/episode_groups}(#28)과 상세 {@code tv/episode_group/{groupId}}를
 * 언어 칸 없이 부른다 — 이름·회차 제목을 쓰지 않고 TMDB 원래 시즌·화와 {@code order}만 쓴다(LD-18).
 *
 * <p>404는 「TMDB에 그 작품이 없다」로 따로 낸다 — 미리보기·추가는 404, 다시 받기는 흐름이 502로 바꾼다. 그 밖의 실패는 전부 {@code
 * tmdb-unavailable}이다.
 */
@Service
public class TmdbTvClient {

  static final Duration CALL_LIMIT = Duration.ofMillis(2_500);

  /** TMDB {@code append_to_response}가 한 번에 받는 상한. */
  static final int SEASONS_PER_REQUEST = 20;

  /** 영화는 시즌 1·1화인 회차 하나다(SD-32). */
  static final int MOVIE_SEASON = 1;

  static final int MOVIE_EPISODE = 1;

  private static final String KO = "ko-KR";
  private static final String EN = "en-US";

  private final RestClient tmdbRestClient;
  private final ProviderCallRunner runner;

  public TmdbTvClient(
      @Qualifier("tmdbRestClient") RestClient tmdbRestClient, ProviderCallRunner runner) {
    this.tmdbRestClient = tmdbRestClient;
    this.runner = runner;
  }

  /**
   * 검색 결과 한 줄. 빈 값({@code text()} 기준)은 null이다 — {@code firstAirDate}는 원문 {@code YYYY-MM-DD}. 후보 응답의
   * 이름 채우기는 흐름이 한다(§2).
   *
   * @param title TV {@code name}, 영화 {@code title}
   * @param originalTitle TV {@code original_name}, 영화 {@code original_title}
   * @param firstAirDate TV {@code first_air_date}, 영화 {@code release_date}
   * @param popularity TMDB {@code popularity} — TV·영화를 섞는 순서의 축(LD-15). 없으면 0
   * @param posterPath 대표 포스터 {@code poster_path}({@code /}로 시작). 없으면 null — 티어리스트 포스터 후보만 쓴다
   */
  public record SearchItem(
      long tmdbId,
      TitleKind kind,
      String title,
      String originalTitle,
      String firstAirDate,
      double popularity,
      String posterPath) {

    /** 포스터 경로 없이 — 같이보기 작품 후보는 포스터를 보지 않는다. */
    public SearchItem(
        long tmdbId,
        TitleKind kind,
        String title,
        String originalTitle,
        String firstAirDate,
        double popularity) {
      this(tmdbId, kind, title, originalTitle, firstAirDate, popularity, null);
    }

    public TmdbTitleKey key() {
      return new TmdbTitleKey(kind, tmdbId);
    }
  }

  /**
   * 회차 뼈대의 재료 — 작품명 한·영, 원어 이름·언어, 시즌 0을 뺀 회차 전부, 특별편 수.
   *
   * @param episodes (시즌, 화) 순
   */
  public record Show(
      long tmdbId,
      String nameKo,
      String nameEn,
      String originalName,
      String originalLanguage,
      List<ShowEpisode> episodes,
      int specialsCount) {}

  /** TMDB 회차 한 줄. 제목·방영일·분은 없을 수 있다. */
  public record ShowEpisode(
      int seasonNumber,
      int episodeNumber,
      String titleKo,
      String titleEn,
      LocalDate airDate,
      Integer runtimeMin) {}

  /**
   * 배경 목록(#27)의 재료 — TMDB가 준 그대로다.
   *
   * @param backdropPath 작품의 대표 배경 {@code backdrop_path}, 없으면 null
   * @param images {@code images.backdrops} TMDB 순서
   */
  public record Backdrops(String backdropPath, List<BackdropImage> images) {}

  /**
   * 배경 한 장.
   *
   * @param language {@code iso_639_1} — 언어 없는(글자 없는) 그림이면 null
   */
  public record BackdropImage(String filePath, int width, int height, String language) {}

  /**
   * 그룹 목록 한 줄({@code tv/{id}/episode_groups}).
   *
   * @param type TMDB 그룹 종류 1~7, 없으면 0
   */
  public record EpisodeGroupSummary(String groupId, String name, int type) {}

  /**
   * 그룹 상세({@code tv/episode_group/{groupId}}) — 묶음은 TMDB가 준 순서(그 순서가 {@code order} 순이 아닐 수 있다).
   *
   * @param name 그룹 이름, 없으면 null
   * @param type TMDB 그룹 종류, 없으면 0
   */
  public record EpisodeGroup(String groupId, String name, int type, List<GroupPart> parts) {}

  /**
   * 그룹 안 묶음 하나.
   *
   * @param order TMDB {@code order}(0부터, 빈 번호가 있을 수 있다)
   */
  public record GroupPart(int order, List<GroupEpisode> episodes) {}

  /**
   * 묶음 안 회차 하나 — TMDB 원래 시즌·화와 묶음 안 {@code order}.
   *
   * @param order 없으면 묶음 안 자리(0부터)
   * @param showId 그 회차의 TMDB 작품 번호, 없으면 null — 다른 작품의 그룹을 가려낸다(LD-19)
   */
  public record GroupEpisode(int seasonNumber, int episodeNumber, int order, Long showId) {}

  /**
   * 그 작품의 에피소드 그룹 목록(#28) — TMDB 순서 그대로. 언어 칸 없이 부른다(이름은 언어와 무관하다).
   *
   * @throws CowatchException 404 포함 전부 {@code tmdb-unavailable}, 마감이면 {@code collect-timeout}
   */
  public List<EpisodeGroupSummary> fetchEpisodeGroups(long tmdbId, CollectDeadline deadline) {
    String what = "tv/" + tmdbId + "/episode_groups";
    JsonNode body =
        get(deadline, builder -> builder.path("/3/tv/{id}/episode_groups").build(tmdbId), what)
            .orElseThrow(
                () ->
                    CowatchException.tmdbUnavailable(
                        "TMDB %s returned 404 — the title is gone from TMDB".formatted(what)));
    List<EpisodeGroupSummary> groups = new ArrayList<>();
    for (JsonNode group : body.path("results")) {
      String groupId = text(group.path("id"));
      if (groupId == null) {
        continue;
      }
      groups.add(
          new EpisodeGroupSummary(groupId, text(group.path("name")), group.path("type").asInt(0)));
    }
    return List.copyOf(groups);
  }

  /**
   * 그룹 상세 하나(#6·#28·#29) — TMDB에 없는 그룹은 비어 있다. 회차 제목은 쓰지 않으므로 언어 칸 없이 부른다.
   *
   * @throws CowatchException 404가 아닌 실패는 {@code tmdb-unavailable}, 마감이면 {@code collect-timeout}
   */
  public Optional<EpisodeGroup> fetchEpisodeGroup(String groupId, CollectDeadline deadline) {
    return get(
            deadline,
            builder -> builder.path("/3/tv/episode_group/{groupId}").build(groupId),
            "tv/episode_group/" + groupId)
        .map(body -> episodeGroup(groupId, body));
  }

  private static EpisodeGroup episodeGroup(String groupId, JsonNode body) {
    List<GroupPart> parts = new ArrayList<>();
    for (JsonNode part : body.path("groups")) {
      List<GroupEpisode> episodes = new ArrayList<>();
      int position = 0;
      for (JsonNode episode : part.path("episodes")) {
        JsonNode season = episode.path("season_number");
        JsonNode number = episode.path("episode_number");
        if (season.isIntegralNumber() && number.isIntegralNumber()) {
          episodes.add(
              new GroupEpisode(
                  season.asInt(),
                  number.asInt(),
                  episode.path("order").isIntegralNumber()
                      ? episode.path("order").asInt()
                      : position,
                  episode.path("show_id").isIntegralNumber()
                      ? episode.path("show_id").asLong()
                      : null));
        }
        position++;
      }
      parts.add(new GroupPart(part.path("order").asInt(0), List.copyOf(episodes)));
    }
    return new EpisodeGroup(
        groupId, text(body.path("name")), body.path("type").asInt(0), List.copyOf(parts));
  }

  /** {@code search/tv}·{@code search/movie} 첫 쪽(ko-KR, 성인물 제외) — TMDB 순서 그대로. */
  public List<SearchItem> searchByName(TitleKind kind, String query, CollectDeadline deadline) {
    String what = "search/" + kindPath(kind);
    JsonNode body =
        get(
                deadline,
                builder ->
                    builder
                        .path("/3/" + what)
                        .queryParam("query", query)
                        .queryParam("language", KO)
                        .queryParam("include_adult", "false")
                        .queryParam("page", 1)
                        .build(),
                what)
            .orElseThrow(() -> CowatchException.tmdbUnavailable("TMDB " + what + " returned 404"));
    List<SearchItem> items = new ArrayList<>();
    for (JsonNode result : body.path("results")) {
      items.add(searchItem(kind, result));
    }
    return items;
  }

  /**
   * {@code tv/{id}}·{@code movie/{id}} 한 번 — 없는 ID는 비어 있다(검색의 「없는 ID 숫자」는 오류가 아니라 빈 결과다, US-1.5).
   */
  public Optional<SearchItem> findById(TitleKind kind, long tmdbId, CollectDeadline deadline) {
    return get(
            deadline,
            builder ->
                builder
                    .path("/3/" + kindPath(kind) + "/{id}")
                    .queryParam("language", KO)
                    .build(tmdbId),
            kindPath(kind) + "/" + tmdbId)
        .map(body -> searchItem(kind, body));
  }

  /**
   * 회차 뼈대 — 한국어·영어 각각 {@code tv/{id}}를 시즌 20개씩 붙여 받는다.
   *
   * @throws CowatchException 404면 {@code not-found}, 그 밖은 {@code tmdb-unavailable}·{@code
   *     collect-timeout}
   */
  public Show fetchShow(long tmdbId, CollectDeadline deadline) {
    List<Integer> guessed = IntStream.rangeClosed(1, SEASONS_PER_REQUEST).boxed().toList();
    JsonNode ko =
        showRequest(tmdbId, KO, guessed, deadline)
            .orElseThrow(() -> CowatchException.tmdbTitleNotFound(tmdbId));

    List<Integer> seasonNumbers = new ArrayList<>();
    int specials = 0;
    for (JsonNode season : ko.path("seasons")) {
      int number = season.path("season_number").asInt(-1);
      if (number == 0) {
        specials += season.path("episode_count").asInt(0);
      } else if (number > 0) {
        seasonNumbers.add(number);
      }
    }
    seasonNumbers.sort(Integer::compareTo);

    Map<Integer, JsonNode> koSeasons = new HashMap<>();
    collectSeasons(ko, seasonNumbers, koSeasons);
    List<Integer> notYet = seasonNumbers.stream().filter(n -> !koSeasons.containsKey(n)).toList();
    for (List<Integer> chunk : chunks(notYet)) {
      JsonNode more = requireShow(tmdbId, KO, chunk, deadline);
      collectSeasons(more, chunk, koSeasons);
    }

    Map<Integer, JsonNode> enSeasons = new HashMap<>();
    String nameEn = null;
    List<List<Integer>> enChunks =
        seasonNumbers.isEmpty() ? List.of(List.of()) : chunks(seasonNumbers);
    for (List<Integer> chunk : enChunks) {
      JsonNode en = requireShow(tmdbId, EN, chunk, deadline);
      if (nameEn == null) {
        nameEn = text(en.path("name"));
      }
      collectSeasons(en, chunk, enSeasons);
    }

    List<ShowEpisode> episodes = new ArrayList<>();
    for (int number : seasonNumbers) {
      JsonNode koSeason = koSeasons.get(number);
      if (koSeason == null) {
        throw CowatchException.tmdbUnavailable(
            "TMDB tv/%d response has no season %d".formatted(tmdbId, number));
      }
      Map<Integer, String> enTitles = new HashMap<>();
      JsonNode enSeason = enSeasons.get(number);
      if (enSeason != null) {
        for (JsonNode episode : enSeason.path("episodes")) {
          enTitles.put(episode.path("episode_number").asInt(), text(episode.path("name")));
        }
      }
      for (JsonNode episode : koSeason.path("episodes")) {
        int episodeNumber = episode.path("episode_number").asInt(-1);
        if (episodeNumber < 0) {
          continue;
        }
        episodes.add(
            new ShowEpisode(
                number,
                episodeNumber,
                text(episode.path("name")),
                enTitles.get(episodeNumber),
                date(episode.path("air_date")),
                episode.path("runtime").isNumber() ? episode.path("runtime").asInt() : null));
      }
    }
    episodes.sort(
        (a, b) ->
            a.seasonNumber() != b.seasonNumber()
                ? Integer.compare(a.seasonNumber(), b.seasonNumber())
                : Integer.compare(a.episodeNumber(), b.episodeNumber()));

    return new Show(
        tmdbId,
        text(ko.path("name")),
        nameEn,
        text(ko.path("original_name")),
        text(ko.path("original_language")),
        List.copyOf(episodes),
        specials);
  }

  /**
   * 영화의 회차 뼈대 — {@code movie/{id}}를 한국어·영어 각 한 번 받아 회차 하나(시즌 1·1화)로 만든다(SD-32, §5.2 8항).
   *
   * <p>회차 제목 한·영 = 영화 {@code title}, 방영일 = {@code release_date}, 분 = {@code runtime}, 특별편 0. 작품명
   * 규칙의 원어 이름·언어는 {@code original_title}·{@code original_language}다. 회차 제목 한·영에도 작품명과 같은 규칙(§5.2
   * 6항)을 건다 — 그 언어 번역이 없는 영화의 {@code title}은 원제라 null이다. 작품명({@link Show#nameKo()}·{@link
   * Show#nameEn()})은 TMDB 값 그대로 두고 저장하는 쪽이 규칙을 건다. 개봉일이 없거나 미래면 병합이 방영 전으로 센다(SD-20).
   *
   * @throws CowatchException 404면 {@code not-found}, 그 밖은 {@code tmdb-unavailable}·{@code
   *     collect-timeout}
   */
  public Show fetchMovie(long tmdbId, CollectDeadline deadline) {
    JsonNode ko =
        movieRequest(tmdbId, KO, deadline)
            .orElseThrow(() -> CowatchException.tmdbTitleNotFound("movie", tmdbId));
    JsonNode en =
        movieRequest(tmdbId, EN, deadline)
            .orElseThrow(
                () ->
                    CowatchException.tmdbUnavailable(
                        "TMDB movie/%d returned 404 mid-collect".formatted(tmdbId)));
    String titleKo = text(ko.path("title"));
    String titleEn = text(en.path("title"));
    String originalTitle = text(ko.path("original_title"));
    String originalLanguage = text(ko.path("original_language"));
    return new Show(
        tmdbId,
        titleKo,
        titleEn,
        originalTitle,
        originalLanguage,
        List.of(
            new ShowEpisode(
                MOVIE_SEASON,
                MOVIE_EPISODE,
                TmdbMerge.localizedTitle(titleKo, originalTitle, originalLanguage, "ko"),
                TmdbMerge.localizedTitle(titleEn, originalTitle, originalLanguage, "en"),
                date(ko.path("release_date")),
                ko.path("runtime").isNumber() ? ko.path("runtime").asInt() : null)),
        0);
  }

  /**
   * 배경 목록(#27) — {@code {tv|movie}/{id}}를 {@code language=ko-KR}·{@code
   * append_to_response=images}·{@code include_image_language=null}로 한 번(LD-12). 거르기·순서는 흐름이 한다(TMDB
   * 거르기에 기대지 않는다, SPEC §6.1).
   *
   * @throws CowatchException 404 포함 전부 {@code tmdb-unavailable}, 마감이면 {@code collect-timeout}
   */
  public Backdrops fetchBackdrops(TmdbTitleKey key, CollectDeadline deadline) {
    String what = kindPath(key.kind()) + "/" + key.tmdbId();
    JsonNode body =
        get(
                deadline,
                builder ->
                    builder
                        .path("/3/" + kindPath(key.kind()) + "/{id}")
                        .queryParam("language", KO)
                        .queryParam("append_to_response", "images")
                        .queryParam("include_image_language", "null")
                        .build(key.tmdbId()),
                what)
            .orElseThrow(
                () ->
                    CowatchException.tmdbUnavailable(
                        "TMDB %s returned 404 — the title is gone from TMDB".formatted(what)));
    List<BackdropImage> images = new ArrayList<>();
    for (JsonNode image : body.path("images").path("backdrops")) {
      String filePath = text(image.path("file_path"));
      if (filePath == null) {
        continue;
      }
      images.add(
          new BackdropImage(
              filePath,
              image.path("width").asInt(0),
              image.path("height").asInt(0),
              text(image.path("iso_639_1"))));
    }
    return new Backdrops(text(body.path("backdrop_path")), List.copyOf(images));
  }

  private Optional<JsonNode> movieRequest(long tmdbId, String language, CollectDeadline deadline) {
    return get(
        deadline,
        builder -> builder.path("/3/movie/{id}").queryParam("language", language).build(tmdbId),
        "movie/" + tmdbId);
  }

  private JsonNode requireShow(
      long tmdbId, String language, List<Integer> seasons, CollectDeadline deadline) {
    return showRequest(tmdbId, language, seasons, deadline)
        .orElseThrow(
            () ->
                CowatchException.tmdbUnavailable(
                    "TMDB tv/%d returned 404 mid-collect".formatted(tmdbId)));
  }

  private Optional<JsonNode> showRequest(
      long tmdbId, String language, List<Integer> seasons, CollectDeadline deadline) {
    return get(
        deadline,
        builder -> {
          builder.path("/3/tv/{id}").queryParam("language", language);
          if (!seasons.isEmpty()) {
            builder.queryParam(
                "append_to_response",
                String.join(",", seasons.stream().map(n -> "season/" + n).toList()));
          }
          return builder.build(tmdbId);
        },
        "tv/" + tmdbId);
  }

  /** 한 번의 GET — 404는 비어 있고, 그 밖의 비정상은 {@code tmdb-unavailable}이다. */
  private Optional<JsonNode> get(
      CollectDeadline deadline, Function<UriBuilder, URI> uri, String what) {
    return runner.call(
        deadline,
        CALL_LIMIT,
        () -> {
          try {
            return tmdbRestClient
                .get()
                .uri(uri)
                .exchange(
                    (request, response) -> {
                      int status = response.getStatusCode().value();
                      if (status == 404) {
                        return Optional.<JsonNode>empty();
                      }
                      if (status < 200 || status >= 300) {
                        throw CowatchException.tmdbUnavailable(
                            "TMDB %s returned %d".formatted(what, status));
                      }
                      JsonNode body = response.bodyTo(JsonNode.class);
                      if (body == null) {
                        throw CowatchException.tmdbUnavailable(
                            "TMDB %s returned an empty body".formatted(what));
                      }
                      return Optional.of(body);
                    });
          } catch (RestClientException exception) {
            throw CowatchException.tmdbUnavailable(
                "TMDB %s failed: %s".formatted(what, exception.getClass().getSimpleName()));
          }
        },
        () ->
            CowatchException.tmdbUnavailable(
                "TMDB %s exceeded %dms".formatted(what, CALL_LIMIT.toMillis())));
  }

  private static void collectSeasons(
      JsonNode response, List<Integer> wanted, Map<Integer, JsonNode> into) {
    for (int number : wanted) {
      JsonNode season = response.get("season/" + number);
      if (season != null && season.isObject()) {
        into.put(number, season);
      }
    }
  }

  private static List<List<Integer>> chunks(List<Integer> values) {
    List<List<Integer>> chunks = new ArrayList<>();
    for (int from = 0; from < values.size(); from += SEASONS_PER_REQUEST) {
      chunks.add(values.subList(from, Math.min(values.size(), from + SEASONS_PER_REQUEST)));
    }
    return chunks;
  }

  /** TMDB 주소의 종류 마디. */
  static String kindPath(TitleKind kind) {
    return kind == TitleKind.MOVIE ? "movie" : "tv";
  }

  /**
   * 검색 결과·ID 조회 한 줄 — TV는 {@code name}·{@code first_air_date}, 영화는 {@code title}·{@code
   * release_date}.
   */
  private static SearchItem searchItem(TitleKind kind, JsonNode node) {
    boolean movie = kind == TitleKind.MOVIE;
    return new SearchItem(
        node.path("id").asLong(),
        kind,
        text(node.path(movie ? "title" : "name")),
        text(node.path(movie ? "original_title" : "original_name")),
        text(node.path(movie ? "release_date" : "first_air_date")),
        node.path("popularity").isNumber() ? node.path("popularity").asDouble() : 0,
        text(node.path("poster_path")));
  }

  /** 빈 문자열은 없는 값이다 — TMDB는 값이 없을 때 {@code ""}를 준다. */
  static String text(JsonNode node) {
    if (node == null || !node.isString()) {
      return null;
    }
    String value = node.stringValue();
    return value.isBlank() ? null : value;
  }

  private static LocalDate date(JsonNode node) {
    String value = text(node);
    if (value == null) {
      return null;
    }
    try {
      return LocalDate.parse(value);
    } catch (DateTimeParseException exception) {
      return null;
    }
  }
}
