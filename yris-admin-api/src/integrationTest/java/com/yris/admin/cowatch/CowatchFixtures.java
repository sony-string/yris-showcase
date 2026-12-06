package com.yris.admin.cowatch;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import com.yris.admin.cowatch.dto.interdomain.command.AttachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshNetflixCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportNetflixRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.service.CowatchCollectService;
import com.yris.admin.cowatch.service.CowatchTvingService;
import com.yris.admin.cowatch.service.TmdbTvClient;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroupSummary;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupEpisode;
import com.yris.admin.cowatch.service.TmdbTvClient.GroupPart;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.CowatchLegacyLinks;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.LongStream;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * 같이보기 통합 테스트 픽스처 — SPEC §1의 예시 값(프리렌 TMDB 209867 · 넷플릭스 81726714 · 회차 ID = 81700000 + 화)을 쓴다.
 *
 * <p>영화 픽스처는 벼랑 위의 포뇨(TMDB 12429·넷플릭스 70106454·100분)다 — 회차 하나(시즌 1·1화), 넷플릭스 회차 ID = 작품 ID(SD-32).
 *
 * <p>작품·회차는 실제 흐름(작품 추가·끼우기)으로 만들고, 흐름으로 만들 수 없는 상태(사라짐·빈 칸)만 원문 SQL로 고친다. 외부 클라이언트(TMDB)는 가짜라 이
 * 픽스처가 그 응답을 심는다. 넷플릭스는 서버가 부르지 않으므로 어드민 확장이 모은 결과를 올리기 본문({@code collected}·{@code
 * manualChecks})으로 만든다(SPEC §3.5).
 */
final class CowatchFixtures {

  static final long FRIEREN_TMDB = 209_867L;
  static final long FRIEREN_NETFLIX = 81_726_714L;
  static final LocalDate FRIEREN_FIRST_AIR = LocalDate.of(2023, 9, 29);

  /** 영화 픽스처(SPEC §1) — 벼랑 위의 포뇨. TMDB 12429는 TV 「Téléfrançais!」에도 있다(SD-32). */
  static final long PONYO_TMDB = 12_429L;

  static final long PONYO_NETFLIX = 70_106_454L;
  static final LocalDate PONYO_RELEASE = LocalDate.of(2008, 7, 19);

  /** 올리기 본문의 어드민 확장 버전 — 이력 {@code detail}에 그대로 남는다. */
  static final String EXTENSION_VERSION = "0.1.0";

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final JdbcClient cowatchDb;
  private final JdbcClient coreDb;
  private final TmdbTvClient tmdbTvClient;
  private final CowatchTvingService tvingService;
  private final CowatchCollectService collectService;

  CowatchFixtures(
      JdbcClient cowatchDb,
      JdbcClient coreDb,
      TmdbTvClient tmdbTvClient,
      CowatchCollectService collectService,
      CowatchTvingService tvingService) {
    this.cowatchDb = cowatchDb;
    this.coreDb = coreDb;
    this.tmdbTvClient = tmdbTvClient;
    this.collectService = collectService;
    this.tvingService = tvingService;
  }

  CowatchTvingService tvingService() {
    return tvingService;
  }

  // ─────────────────────────── 외부 응답 ───────────────────────────

  static long video(int number) {
    return 81_700_000L + number;
  }

  static List<Long> videos(int from, int to) {
    return LongStream.rangeClosed(from, to).map(n -> 81_700_000L + n).boxed().toList();
  }

  static ShowEpisode episode(int season, int number, LocalDate airDate, Integer minutes) {
    return new ShowEpisode(
        season,
        number,
        "%d기 %d화".formatted(season, number),
        "S%dE%d".formatted(season, number),
        airDate,
        minutes);
  }

  /** 1시즌 {@code count}화, 매주 방영, 26분, 특별편 26. */
  static Show frierenShow(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int number = 1; number <= count; number++) {
      episodes.add(episode(1, number, FRIEREN_FIRST_AIR.plusWeeks(number - 1), 26));
    }
    return new Show(
        FRIEREN_TMDB, "장송의 프리렌", "Frieren: Beyond Journey's End", "葬送のフリーレン", "ja", episodes, 26);
  }

  /** 영화 뼈대 — 회차 하나(시즌 1·1화), 제목 = 영화 제목, {@code minutes}분(SPEC §5.2 8항). */
  static Show ponyoMovie(Integer minutes) {
    return new Show(
        PONYO_TMDB,
        "벼랑 위의 포뇨",
        "Ponyo",
        "崖の上のポニョ",
        "ja",
        List.of(new ShowEpisode(1, 1, "벼랑 위의 포뇨", "Ponyo", PONYO_RELEASE, minutes)),
        0);
  }

  /** TMDB TV 12429 「Téléfrançais!」 — 영화 포뇨와 번호가 같은 TV 작품. */
  static Show telefrancais() {
    return new Show(
        PONYO_TMDB,
        "Téléfrançais!",
        "Téléfrançais!",
        "Téléfrançais!",
        "fr",
        List.of(episode(1, 1, LocalDate.of(1984, 1, 1), 15)),
        0);
  }

  static Show show(long tmdbId, String nameKo, List<ShowEpisode> episodes) {
    return new Show(tmdbId, nameKo, nameKo + " (en)", "原題" + tmdbId, "ja", episodes, 0);
  }

  static Show withEpisodes(Show show, List<ShowEpisode> episodes) {
    return new Show(
        show.tmdbId(),
        show.nameKo(),
        show.nameEn(),
        show.originalName(),
        show.originalLanguage(),
        episodes,
        show.specialsCount());
  }

  /** 약사의 혼잣말(TMDB 220542) — TMDB는 1시즌으로 이어 센다. 1시즌 {@code count}화, 2023-10-22부터 매주, 24분. */
  static final long APOTHECARY_TMDB = 220_542L;

  static Show apothecaryShow(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int number = 1; number <= count; number++) {
      episodes.add(episode(1, number, LocalDate.of(2023, 10, 22).plusWeeks(number - 1), 24));
    }
    return new Show(
        APOTHECARY_TMDB, "약사의 혼잣말", "The Apothecary Diaries", "薬屋のひとりごと", "ja", episodes, 0);
  }

  /** 프리렌 그룹 「Seasons」 — 특별편 26·1시즌 28·2시즌 10화(TMDB 2026-10-12 응답을 줄인 픽스처). */
  static final String SEASONS = "679231eba8ce3489ceb57efc";

  /** 프리렌 그룹 「Cours」 — 16·12·10화. */
  static final String COURS = "64f988c1ffc9de00c4a24917";

  /**
   * 프리렌 그룹 하나 — {@code testFixtures/resources/cowatch/tmdb/}의 줄인 TMDB 응답을 읽는다. TMDB 클라이언트가 가짜라 해석한
   * 모양을 여기서 만든다(실제 해석은 단위 테스트 케이스 194).
   */
  static EpisodeGroup frierenGroup(String groupId) {
    JsonNode body = readFixture("frieren-209867-episode-group-" + groupId);
    List<GroupPart> parts = new ArrayList<>();
    for (JsonNode part : body.path("groups")) {
      List<GroupEpisode> episodes = new ArrayList<>();
      for (JsonNode episode : part.path("episodes")) {
        episodes.add(
            new GroupEpisode(
                episode.path("season_number").asInt(),
                episode.path("episode_number").asInt(),
                episode.path("order").asInt(),
                episode.path("show_id").asLong()));
      }
      parts.add(new GroupPart(part.path("order").asInt(), List.copyOf(episodes)));
    }
    return new EpisodeGroup(
        groupId, body.path("name").asString(), body.path("type").asInt(), List.copyOf(parts));
  }

  /** 프리렌 그룹 목록 다섯 — TMDB 순서. */
  static List<EpisodeGroupSummary> frierenGroups() {
    List<EpisodeGroupSummary> groups = new ArrayList<>();
    for (JsonNode group : readFixture("frieren-209867-episode-groups").path("results")) {
      groups.add(
          new EpisodeGroupSummary(
              group.path("id").asString(),
              group.path("name").asString(),
              group.path("type").asInt()));
    }
    return groups;
  }

  /**
   * 손으로 만든 그룹 — TMDB 1시즌을 앞에서부터 {@code sizes}화씩 묶음 순서 1, 2, …로 나눈다.
   *
   * @param showId 회차 {@code show_id}
   */
  static EpisodeGroup group(String groupId, String name, long showId, int... sizes) {
    List<GroupPart> parts = new ArrayList<>();
    int next = 1;
    for (int index = 0; index < sizes.length; index++) {
      List<GroupEpisode> episodes = new ArrayList<>();
      for (int order = 0; order < sizes[index]; order++) {
        episodes.add(new GroupEpisode(1, next++, order, showId));
      }
      parts.add(new GroupPart(index + 1, List.copyOf(episodes)));
    }
    return new EpisodeGroup(groupId, name, 6, List.copyOf(parts));
  }

  void stubGroup(EpisodeGroup group) {
    given(tmdbTvClient.fetchEpisodeGroup(eq(group.groupId()), any()))
        .willReturn(Optional.of(group));
  }

  private static JsonNode readFixture(String name) {
    try (InputStream in =
        CowatchFixtures.class.getResourceAsStream("/cowatch/tmdb/" + name + ".json")) {
      if (in == null) {
        throw new IllegalStateException("fixture not found: " + name);
      }
      return MAPPER.readTree(in);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  /**
   * 어드민 확장이 모은 넷플릭스 작품 하나 — 올리기 본문의 {@code CollectedTitle}(SPEC §3.5). 회차는 「시즌 1」 1화부터, 제목은 「넷플릭스
   * n화」.
   *
   * @param title 넷플릭스 작품명, null이면 키를 null로 둔다
   */
  static ObjectNode netflix(long netflixTitleId, String title, List<Long> videoIds) {
    ObjectNode collected = JSON.objectNode();
    collected.put("netflixTitleId", netflixTitleId);
    if (title == null) {
      collected.putNull("title");
    } else {
      collected.put("title", title);
    }
    ArrayNode episodes = collected.putArray("episodes");
    for (int index = 0; index < videoIds.size(); index++) {
      episodes
          .addObject()
          .put("videoId", videoIds.get(index))
          .put("seasonName", "시즌 1")
          .put("number", index + 1)
          .put("title", "넷플릭스 " + (index + 1) + "화");
    }
    return collected;
  }

  /**
   * 어드민 확장이 모은 넷플릭스 영화 — 회차 하나, 회차 ID = 작품 ID, 시즌 이름 null, 번호 1(ARCH §5.4).
   *
   * @param title 넷플릭스 작품명
   */
  static ObjectNode netflixMovie(long netflixTitleId, String title) {
    ObjectNode collected = JSON.objectNode();
    collected.put("netflixTitleId", netflixTitleId);
    collected.put("title", title);
    collected
        .putArray("episodes")
        .addObject()
        .put("videoId", netflixTitleId)
        .putNull("seasonName")
        .put("number", 1)
        .put("title", title);
    return collected;
  }

  /** 다시 수집 본문의 {@code collected} 배열. */
  static ArrayNode collected(JsonNode... titles) {
    ArrayNode list = JSON.arrayNode();
    for (JsonNode title : titles) {
      list.add(title);
    }
    return list;
  }

  /** 직접 링크 확인 답 한 줄 — {@code parentShowId}·{@code type}은 null이면 null 키. */
  static ObjectNode manualCheck(long videoId, Long parentShowId, String type) {
    ObjectNode check = JSON.objectNode().put("videoId", videoId);
    if (parentShowId == null) {
      check.putNull("parentShowId");
    } else {
      check.put("parentShowId", parentShowId);
    }
    if (type == null) {
      check.putNull("type");
    } else {
      check.put("type", type);
    }
    return check;
  }

  /** 다시 수집 본문의 {@code manualChecks} 배열. */
  static ArrayNode manualChecks(JsonNode... checks) {
    return collected(checks);
  }

  static long netflixTitleIdOf(JsonNode collected) {
    return collected.path("netflixTitleId").asLong();
  }

  // ─────────────────────────── 흐름으로 만들기 ───────────────────────────

  void stubShow(Show show) {
    given(tmdbTvClient.fetchShow(eq(show.tmdbId()), any())).willReturn(show);
  }

  long createTitle(Show show) {
    stubShow(show);
    return collectService
        .create(
            new CreateCowatchTitleCommand(
                JsonNodeFactory.instance.numberNode(show.tmdbId()),
                null,
                AdminSessionTestSupport.ACCOUNT_ID))
        .cowatchTitleId();
  }

  void stubMovie(Show movie) {
    given(tmdbTvClient.fetchMovie(eq(movie.tmdbId()), any())).willReturn(movie);
  }

  /** 영화 작품 추가 — 본문 {@code {tmdbId, kind: "MOVIE"}}. */
  long createMovie(Show movie) {
    stubMovie(movie);
    return collectService
        .create(
            new CreateCowatchTitleCommand(
                JsonNodeFactory.instance.numberNode(movie.tmdbId()),
                JsonNodeFactory.instance.stringNode("MOVIE"),
                AdminSessionTestSupport.ACCOUNT_ID))
        .cowatchTitleId();
  }

  /** 포뇨 100분, 넷플릭스 70106454가 끼워진 영화 작품. */
  long linkedPonyo() {
    long titleId = createMovie(ponyoMovie(100));
    attach(titleId, netflixMovie(PONYO_NETFLIX, "벼랑 위의 포뇨"), "WIKIDATA");
    return titleId;
  }

  /** 끼우기 — 미리 모은 {@code collected}를 그대로 올린다. */
  NetflixCollectResult attach(long titleId, JsonNode collected, String foundBy) {
    return collectService.attach(
        new AttachNetflixTitleCommand(
            titleId, collected, foundBy, EXTENSION_VERSION, AdminSessionTestSupport.ACCOUNT_ID));
  }

  /** 다시 수집 — 붙은 작품마다 모은 결과와 직접 링크 답을 올린다. */
  NetflixCollectResult refresh(long titleId, JsonNode collected, JsonNode manualChecks) {
    return collectService.netflixRefresh(
        new RefreshNetflixCommand(
            titleId,
            collected,
            manualChecks,
            EXTENSION_VERSION,
            AdminSessionTestSupport.ACCOUNT_ID));
  }

  /** 다시 수집 실패 보고(#23) — 확장 수집이 실패했다. */
  CowatchTitleResult reportFailure(long titleId, String code, String reason, Long netflixTitleId) {
    return collectService.reportRefreshFailure(
        new ReportNetflixRefreshFailureCommand(
            titleId,
            code,
            reason,
            netflixTitleId == null ? null : JSON.numberNode(netflixTitleId),
            EXTENSION_VERSION,
            AdminSessionTestSupport.ACCOUNT_ID));
  }

  /**
   * 링크 직접 넣기.
   *
   * @param owner 확장이 확인한 소속 작품, 그 칸의 지금 자동 링크나 사라진 링크 ID면 null
   */
  CowatchTitleResult setLink(long titleId, int cumulativeNumber, long videoId, Long owner) {
    return collectService.setNetflixLink(
        new SetNetflixLinkCommand(
            titleId,
            episodeId(titleId, cumulativeNumber),
            JSON.numberNode(videoId),
            owner == null ? null : JSON.numberNode(owner),
            EXTENSION_VERSION,
            AdminSessionTestSupport.ACCOUNT_ID));
  }

  /** 프리렌 38화, 넷플릭스 38화가 전부 자동으로 끼워진 상태. */
  long linkedFrieren() {
    long titleId = createTitle(frierenShow(38));
    attach(titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA");
    return titleId;
  }

  /**
   * SPEC §1 기본 픽스처 — 25화는 사라짐(goneVideoId 81700025), 26화는 링크 빔. {@code linkCount} 36.
   *
   * <p>흐름으로 만들 수 없는 상태라 원문 SQL로 고친다. 읽기는 새 링크 표만 보므로 새 표를 고치고, 두 곳 쓰기(LD-2) 상태를 맞추려고 옛 칸도 같은 값으로
   * 고친다.
   */
  long defaultFrieren() {
    long titleId = linkedFrieren();
    markNetflixGone(titleId, 25);
    clearNetflixLink(titleId, 26);
    return titleId;
  }

  /** 넷플릭스 링크를 사라짐으로 — 새 표와 옛 칸 둘 다. */
  void markNetflixGone(long titleId, int cumulativeNumber) {
    long episodeId = episodeId(titleId, cumulativeNumber);
    cowatchDb
        .sql(
            """
            UPDATE cowatch_episode_link SET gone_video_id = video_id, video_id = NULL
             WHERE cowatch_episode_id = :episodeId AND provider = 'NETFLIX'
            """)
        .param("episodeId", episodeId)
        .update();
    cowatchDb
        .sql(
            """
            UPDATE cowatch_episode SET gone_video_id = netflix_video_id, netflix_video_id = NULL
             WHERE id = :episodeId
            """)
        .param("episodeId", episodeId)
        .update();
  }

  /** 넷플릭스 링크를 빈 칸으로 — 새 표는 행을 지우고 옛 칸은 비운다. */
  void clearNetflixLink(long titleId, int cumulativeNumber) {
    long episodeId = episodeId(titleId, cumulativeNumber);
    cowatchDb
        .sql(
            "DELETE FROM cowatch_episode_link WHERE cowatch_episode_id = :episodeId"
                + " AND provider = 'NETFLIX'")
        .param("episodeId", episodeId)
        .update();
    cowatchDb
        .sql(
            """
            UPDATE cowatch_episode
               SET netflix_video_id = NULL, netflix_title_ref = NULL, link_source = NULL,
                   gone_video_id = NULL
             WHERE id = :episodeId
            """)
        .param("episodeId", episodeId)
        .update();
  }

  // ─────────────────────────── 읽기·고치기 ───────────────────────────

  long episodeId(long titleId, int cumulativeNumber) {
    return cowatchDb
        .sql(
            """
            SELECT id FROM cowatch_episode
             WHERE cowatch_title_id = :titleId AND cumulative_number = :number AND deleted_at IS NULL
            """)
        .param("titleId", titleId)
        .param("number", cumulativeNumber)
        .query(Long.class)
        .single();
  }

  Map<String, Object> episodeRow(long titleId, int cumulativeNumber) {
    return cowatchDb
        .sql(
            """
            SELECT * FROM cowatch_episode
             WHERE cowatch_title_id = :titleId AND cumulative_number = :number AND deleted_at IS NULL
            """)
        .param("titleId", titleId)
        .param("number", cumulativeNumber)
        .query()
        .singleRow();
  }

  Map<String, Object> titleRow(long titleId) {
    return cowatchDb
        .sql("SELECT * FROM cowatch_title WHERE id = :id")
        .param("id", titleId)
        .query()
        .singleRow();
  }

  /** 작품×OTT 상태 행 — 없으면 null(SPEC-FDH-409-admin §5.4). */
  Map<String, Object> ottStatusRow(long titleId, String provider) {
    return cowatchDb
        .sql(
            "SELECT * FROM cowatch_title_ott_status WHERE cowatch_title_id = :titleId"
                + " AND provider = :provider")
        .param("titleId", titleId)
        .param("provider", provider)
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(null);
  }

  Long linkOf(long titleId, int cumulativeNumber) {
    return (Long) episodeRow(titleId, cumulativeNumber).get("netflix_video_id");
  }

  long count(String sql, Map<String, ?> params) {
    return cowatchDb.sql(sql).params(params).query(Long.class).single();
  }

  /**
   * 원문 SQL 한 문장. 옛 넷플릭스 칸·옛 표를 고쳤으면 새 표를 그 값으로 다시 맞춘다 — 읽기는 새 표만 보므로(SPEC-FDH-409-admin §5.5) 옛
   * 모양으로 적은 상태가 V27을 지난 뒤와 같은 모양이 되게 한다.
   */
  void execute(String sql, Map<String, ?> params) {
    cowatchDb.sql(sql).params(params).update();
    if (sql.contains("cowatch_episode") || sql.contains("cowatch_netflix_title")) {
      CowatchLegacyLinks.resyncNetflix(cowatchDb);
    }
  }

  // ─────────────────────────── core 우리 작품 ───────────────────────────

  /** 우리 작품 하나와 시즌별 회차 — 통산은 1부터 잇는다. */
  OurAnime insertAnime(int... episodesPerSeason) {
    long translationId =
        coreDb
            .sql("INSERT INTO translation (ko_text) VALUES ('우리 작품') RETURNING id")
            .query(Long.class)
            .single();
    long animeId =
        coreDb
            .sql(
                """
                INSERT INTO anime (title_translation_id, publish_status)
                VALUES (:translationId, 'closed') RETURNING id
                """)
            .param("translationId", translationId)
            .query(Long.class)
            .single();
    List<Long> episodeIds = new ArrayList<>();
    int absolute = 0;
    for (int season = 1; season <= episodesPerSeason.length; season++) {
      long seasonId =
          coreDb
              .sql(
                  "INSERT INTO season (anime_id, season_number) VALUES (:animeId, :season) RETURNING id")
              .param("animeId", animeId)
              .param("season", season)
              .query(Long.class)
              .single();
      for (int number = 1; number <= episodesPerSeason[season - 1]; number++) {
        absolute++;
        episodeIds.add(
            coreDb
                .sql(
                    """
                    INSERT INTO episode (season_id, anime_id, episode_number, absolute_number)
                    VALUES (:seasonId, :animeId, :number, :absolute) RETURNING id
                    """)
                .param("seasonId", seasonId)
                .param("animeId", animeId)
                .param("number", number)
                .param("absolute", absolute)
                .query(Long.class)
                .single());
      }
    }
    return new OurAnime(animeId, List.copyOf(episodeIds));
  }

  /** 우리 작품과 그 회차 ID(우리 통산 순). */
  record OurAnime(long animeId, List<Long> episodeIds) {

    long episode(int absoluteNumber) {
      return episodeIds.get(absoluteNumber - 1);
    }
  }
}
