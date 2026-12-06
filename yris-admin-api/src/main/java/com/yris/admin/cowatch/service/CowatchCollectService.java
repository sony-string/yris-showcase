package com.yris.admin.cowatch.service;

import com.yris.admin.common.config.NetflixProviderProperties;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.image.TmdbImages;
import com.yris.admin.cowatch.dto.interdomain.command.AttachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshNetflixCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportNetflixRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SelectEpisodeGroupCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.query.NetflixPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbCandidateQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCandidatesResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult.EpisodeTitle;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixConfigResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbBackdropsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbCandidatesResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbEpisodeGroupsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbRefreshResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.NetflixRejectReason;
import com.yris.admin.cowatch.service.CowatchTitleReader.Snapshot;
import com.yris.admin.cowatch.service.ExtensionUploadValidator.RefreshFailure;
import com.yris.admin.cowatch.service.OttMerge.Collected;
import com.yris.admin.cowatch.service.OttMerge.FillPlan;
import com.yris.admin.cowatch.service.OttMerge.Slot;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroup;
import com.yris.admin.cowatch.service.TmdbTvClient.EpisodeGroupSummary;
import com.yris.admin.cowatch.service.TmdbTvClient.SearchItem;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.cowatch.service.WikidataClient.NetflixPairs;
import com.yris.admin.crossdb.cowatch.CowatchDatabaseNames;
import com.yris.admin.crossdb.cowatch.entity.CollectStage;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.FoundBy;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 수집 흐름 — TMDB 검색·저장·다시 받기, 넷플릭스 짝·미리 모으기·끼우기·다시 수집·직접 넣기(ARCH §3).
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> 외부 호출(TMDB·Wikidata)은 트랜잭션 밖에서 끝내고(LD-1), 병합은 {@link
 * CowatchTitleWriter}가 작품 행을 잠근 짧은 트랜잭션에서 한다(LD-2). 이력은 쓰기가 커밋된 뒤 남긴다(LD-5).
 *
 * <p><strong>넷플릭스는 부르지 않는다</strong>(SD-28). 관리자 크롬의 어드민 확장이 모은 결과를 화면이 올리면 형식을 검사해({@link
 * ExtensionUploadValidator}) 합친다. 올린 값으로 쓴 이력 줄에는 {@code collector}·{@code extensionVersion}이
 * 붙는다(§3.7).
 *
 * <p>TMDB·Wikidata를 부르는 요청 하나의 마감은 45초다 — 외부 호출 상한은 남은 시간을 넘지 않고, 받은 뒤에도 마감을 넘겼으면 결과를 버리고 쓰지
 * 않는다(504).
 *
 * <p>실패 표시({@code last_error_*})는 다시 받기·다시 수집만 남긴다. 다른 엔드포인트의 실패는 {@code last_*}를 바꾸지 않는다(SD-8, 케이스
 * 53).
 */
@Service
public class CowatchCollectService {

  /** 후보 검색의 TMDB 주소 — {@code tv/<번호>}·{@code movie/<번호>}, 그 종류의 그 ID만 조회한다(§3.4, SD-33). */
  private static final Pattern TMDB_URL =
      Pattern.compile("themoviedb\\.org/(?:[a-z]{2}(?:-[A-Z]{2})?/)?(tv|movie)/(\\d+)");

  /** TV·영화 이름 결과를 섞는 순서 — {@code popularity} 내림차순. 안정 정렬이라 같으면 TV 먼저, 같은 종류 안은 TMDB 순서다(LD-15). */
  private static final Comparator<SearchItem> BY_POPULARITY =
      Comparator.comparingDouble(SearchItem::popularity).reversed();

  private static final Pattern DIGITS = Pattern.compile("\\d{1,18}");

  /** 이력 {@code collector} — 넷플릭스 결과를 모은 것이 어드민 확장이다(§3.7). */
  private static final String COLLECTOR_EXTENSION = "EXTENSION";

  private final TmdbTvClient tmdbTvClient;
  private final WikidataClient wikidataClient;
  private final CowatchTitleReader reader;
  private final CowatchTitleWriter writer;
  private final CowatchAnimeReader animeReader;
  private final CowatchAuditTrail auditTrail;
  private final NetflixProviderProperties netflixProperties;
  private final Clock clock;

  public CowatchCollectService(
      TmdbTvClient tmdbTvClient,
      WikidataClient wikidataClient,
      CowatchTitleReader reader,
      CowatchTitleWriter writer,
      CowatchAnimeReader animeReader,
      CowatchAuditTrail auditTrail,
      NetflixProviderProperties netflixProperties,
      Clock clock) {
    this.tmdbTvClient = tmdbTvClient;
    this.wikidataClient = wikidataClient;
    this.reader = reader;
    this.writer = writer;
    this.animeReader = animeReader;
    this.auditTrail = auditTrail;
    this.netflixProperties = netflixProperties;
    this.clock = clock;
  }

  // ─────────────────────────── TMDB ───────────────────────────

  /**
   * TMDB 후보 검색 — TV·영화 이름 검색 첫 쪽을 {@code popularity} 내림차순으로 섞고 Wikidata 짝과 저장 여부를 붙인다(FR-2,
   * SD-17·SD-33, LD-15).
   *
   * <p>TMDB 주소면 그 종류의 그 ID만, 숫자만이면 TV ID·영화 ID 결과를 이 순서로 앞에 두고 이름 결과를 (종류, ID) 중복 없이 잇는다. 결과가 없으면
   * 200 빈 목록이다(US-1.5).
   */
  public TmdbCandidatesResult tmdbCandidates(TmdbCandidateQuery query) {
    String term = query.query() == null ? "" : query.query().strip();
    if (term.isEmpty() || term.length() > CowatchRequestValidator.MAX_QUERY_LENGTH) {
      throw CowatchException.invalidQuery("query must be 1 to 100 characters");
    }
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    Map<TmdbTitleKey, SearchItem> found = new LinkedHashMap<>();
    Matcher url = TMDB_URL.matcher(term);
    if (url.find()) {
      TitleKind kind = "movie".equals(url.group(1)) ? TitleKind.MOVIE : TitleKind.TV;
      idLookup(kind, url.group(2), deadline).ifPresent(item -> found.put(item.key(), item));
    } else {
      if (DIGITS.matcher(term).matches()) {
        idLookup(TitleKind.TV, term, deadline).ifPresent(item -> found.put(item.key(), item));
        idLookup(TitleKind.MOVIE, term, deadline).ifPresent(item -> found.put(item.key(), item));
      }
      mixByPopularity(
              tmdbTvClient.searchByName(TitleKind.TV, term, deadline),
              tmdbTvClient.searchByName(TitleKind.MOVIE, term, deadline))
          .forEach(item -> found.putIfAbsent(item.key(), item));
    }
    NetflixPairs pairs = wikidataClient.netflixIdsByTmdb(found.keySet(), deadline);
    deadline.requireOpen();
    Map<TmdbTitleKey, Long> saved = reader.liveIdsByTmdbIds(found.keySet());
    return new TmdbCandidatesResult(
        found.values().stream()
            .map(item -> candidate(item, pairs.netflixIdsOf(item.key()), saved.get(item.key())))
            .toList(),
        pairs.status());
  }

  /** TV 결과 뒤에 영화 결과를 이어 안정 정렬한다 — 같은 값이면 TV 먼저, 같은 종류 안은 TMDB 순서(LD-15). */
  static List<SearchItem> mixByPopularity(List<SearchItem> tv, List<SearchItem> movie) {
    List<SearchItem> mixed = new ArrayList<>(tv.size() + movie.size());
    mixed.addAll(tv);
    mixed.addAll(movie);
    mixed.sort(BY_POPULARITY);
    return mixed;
  }

  /**
   * 후보 한 줄 — 이름·원제는 null을 내지 않는다(§2·§3.5). 빈 쪽은 다른 쪽 값, 둘 다 비면 둘 다 {@code TMDB <tmdbId>}. 「빈」은
   * {@link TmdbTvClient}가 이미 null로 바꾼 값(문자열 아님·공백뿐)이다. 저장 이름의 null 규칙(§5.2 6항)과는 별개다.
   */
  private static TmdbCandidatesResult.Item candidate(
      SearchItem item, List<Long> netflixTitleIds, Long savedCowatchTitleId) {
    String title =
        Objects.requireNonNullElse(
            item.title(),
            Objects.requireNonNullElse(
                item.originalTitle(), CowatchTitleAssembler.tmdbLabel(item.tmdbId())));
    String originalTitle = Objects.requireNonNullElse(item.originalTitle(), title);
    return new TmdbCandidatesResult.Item(
        item.tmdbId(),
        item.kind().name(),
        title,
        originalTitle,
        item.firstAirDate(),
        netflixTitleIds,
        savedCowatchTitleId);
  }

  private Optional<SearchItem> idLookup(TitleKind kind, String digits, CollectDeadline deadline) {
    long tmdbId;
    try {
      tmdbId = Long.parseLong(digits);
    } catch (NumberFormatException exception) {
      return Optional.empty();
    }
    return tmdbId <= 0 ? Optional.empty() : tmdbTvClient.findById(kind, tmdbId, deadline);
  }

  /**
   * 회차 뼈대 — TV는 {@code tv/{id}}, 영화는 {@code movie/{id}}로 받은 회차 하나(SD-32). 병합은 같은 {@link
   * TmdbMerge}다.
   */
  private Show fetchTitle(TmdbTitleKey key, CollectDeadline deadline) {
    return key.kind() == TitleKind.MOVIE
        ? tmdbTvClient.fetchMovie(key.tmdbId(), deadline)
        : tmdbTvClient.fetchShow(key.tmdbId(), deadline);
  }

  /** 저장 전 회차 표 — §5.2를 빈 작품에 적용한 결과. 쓰지 않는다(케이스 18·169). {@code kind}가 없으면 TV다. */
  public TmdbPreviewResult tmdbPreview(TmdbPreviewQuery query) {
    long tmdbId = CowatchRequestValidator.positiveLongQuery(query.tmdbId(), "tmdbId");
    TitleKind kind = CowatchRequestValidator.kindQuery(query.kind());
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    Show show = fetchTitle(new TmdbTitleKey(kind, tmdbId), deadline);
    deadline.requireOpen();
    TmdbMerge.Preview preview = TmdbMerge.preview(show, TmdbMerge.koreanToday(clock));
    return new TmdbPreviewResult(
        preview.rows().stream()
            .map(
                row ->
                    new TmdbPreviewResult.Episode(
                        row.cumulativeNumber(),
                        row.seasonNumber(),
                        row.episodeNumber(),
                        row.titleKo(),
                        row.titleEn(),
                        row.airDate(),
                        row.tmdbRuntimeMin(),
                        row.runtimeSec()))
            .toList(),
        preview.upcomingSkipped(),
        preview.specialsSkipped());
  }

  /**
   * 작품 추가 — 같은 종류·TMDB 작품이 있으면 외부 호출 전에 409다(종류가 다르면 같은 번호여도 저장, SD-32). TMDB 실패(502·504)는 {@code
   * target_id} 없는 실패 줄을 남긴다(§3.7).
   */
  public CowatchTitleResult create(CreateCowatchTitleCommand command) {
    long tmdbId = CowatchRequestValidator.positiveLongBody(command.tmdbId(), "tmdbId");
    TitleKind kind = CowatchRequestValidator.kindBody(command.kind());
    TmdbTitleKey key = new TmdbTitleKey(kind, tmdbId);
    reader
        .liveIdByTmdbId(key)
        .ifPresent(
            existing -> {
              throw CowatchException.titleExists(tmdbId, existing);
            });
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    Show show;
    try {
      show = fetchTitle(key, deadline);
      deadline.requireOpen();
    } catch (CowatchException exception) {
      if (isCollectFailure(exception)) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("tmdbId", tmdbId);
        extra.put("kind", kind.name());
        auditTrail.failed(
            command.actorName(),
            CowatchAuditActions.CREATE,
            null,
            CowatchTitleAssembler.label(null, null, tmdbId),
            CollectStage.TMDB.name(),
            exception.getErrorCode().getSlug(),
            extra);
      }
      throw exception;
    }

    CowatchTitleWriter.CreateOutcome outcome;
    try {
      outcome =
          writer.create(
              kind, show, TmdbMerge.koreanToday(clock), clock.instant(), command.actorName());
    } catch (DataIntegrityViolationException exception) {
      if (violates(exception, CowatchDatabaseNames.TITLE_TMDB_ID_KEY)) {
        throw CowatchException.titleExists(tmdbId, reader.liveIdByTmdbId(key).orElse(null));
      }
      throw exception;
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("tmdbId", tmdbId);
    detail.put("kind", kind.name());
    detail.put("episodeCount", outcome.episodeCount());
    detail.put("upcomingSkipped", outcome.upcomingSkipped());
    detail.put("specialsSkipped", outcome.specialsSkipped());
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.CREATE,
        outcome.result().cowatchTitleId(),
        outcome.label(),
        detail);
    return outcome.result();
  }

  /**
   * TMDB 다시 받기 — 저장된 종류로 부른다(영화는 {@code movie/{id}}, 케이스 174). 고른 그룹이 있으면 그 그룹도 다시 받아 번호를
   * 매긴다(LD-19).
   *
   * <p>실패하면 {@code last_*}만 바꾸고 실패 줄을 남긴다 — TMDB에서 작품·그룹이 사라진 404는 502(케이스 40·202), 그룹을 못 쓰게 됐으면
   * 422다. 같이보기 번호 겹침 409는 실패로 기록하지 않는다(SD-38).
   *
   * <p>TMDB를 받는 사이 다른 어드민이 그룹을 바꾸면 잠근 뒤 알게 된다 — 새 그룹만 다시 받아 한 번 더 합친다(§5.4).
   */
  public TmdbRefreshResult tmdbRefresh(RefreshTmdbCommand command) {
    long titleId = command.cowatchTitleId();
    String actorName = command.actorName();
    Snapshot snapshot = reader.snapshot(titleId);
    TmdbTitleKey key = keyOf(snapshot);
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    Show show = recordingRefreshFailure(titleId, actorName, key, () -> fetchTitle(key, deadline));
    String groupId = snapshot.title().getTmdbEpisodeGroupId();
    CowatchTitleWriter.TmdbRefreshOutcome outcome = null;
    for (int attempt = 0; outcome == null; attempt++) {
      String expected = groupId;
      CowatchTitleWriter.AppliedGroup group =
          recordingRefreshFailure(
              titleId,
              actorName,
              key,
              () -> {
                CowatchTitleWriter.AppliedGroup stored = storedGroup(expected, key, deadline);
                deadline.requireOpen();
                return stored;
              });
      try {
        outcome =
            writer.refreshTmdb(
                titleId, show, group, TmdbMerge.koreanToday(clock), clock.instant(), actorName);
      } catch (CowatchTitleWriter.EpisodeGroupChangedException changed) {
        if (attempt > 0) {
          throw new IllegalStateException(
              "the episode group of cowatch title %d kept changing".formatted(titleId), changed);
        }
        groupId = changed.currentGroupId();
      }
    }
    auditTrail.succeeded(
        actorName,
        CowatchAuditActions.TMDB_REFRESH,
        titleId,
        outcome.label(),
        outcome.auditDetail());
    return new TmdbRefreshResult(withRegistration(outcome.result()), outcome.summary());
  }

  /**
   * 다시 받기 단계의 실패를 {@code last_*}·실패 줄로 남기고 다시 던진다. TMDB 404(작품·그룹이 사라짐)는 502로 바꾼다. 422 {@code
   * tmdb-episode-group-unusable}은 실패 줄에 {@code reason}을 더한다(LD-19).
   */
  private <T> T recordingRefreshFailure(
      long titleId, String actorName, TmdbTitleKey key, Supplier<T> step) {
    try {
      return step.get();
    } catch (CowatchException exception) {
      CowatchException failure =
          exception.getErrorCode() == ErrorCode.NOT_FOUND ? titleGone(key) : exception;
      ErrorCode code = failure.getErrorCode();
      if (isCollectFailure(failure) || code == ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE) {
        Map<String, Object> extra = new LinkedHashMap<>();
        Object reason = failure.getProperties().get("reason");
        if (code == ErrorCode.TMDB_EPISODE_GROUP_UNUSABLE && reason != null) {
          extra.put("reason", reason);
        }
        recordRefreshFailure(
            titleId,
            CollectStage.TMDB,
            code.getSlug(),
            failure.getMessage(),
            actorName,
            CowatchAuditActions.TMDB_REFRESH,
            extra);
      }
      throw failure;
    }
  }

  /** 저장된 작품이 TMDB에서 사라졌다 — 다시 받기·그룹 정하기는 404가 아니라 502다(케이스 40). */
  private static CowatchException titleGone(TmdbTitleKey key) {
    return CowatchException.tmdbUnavailable(
        "TMDB %s/%d returned 404 — the title is gone from TMDB"
            .formatted(TmdbTvClient.kindPath(key.kind()), key.tmdbId()));
  }

  /** 다시 받기의 저장 그룹 — 없으면 그룹 없음. TMDB에서 없어졌으면 502, 못 쓰게 바뀌었으면 422다(LD-19). */
  private CowatchTitleWriter.AppliedGroup storedGroup(
      String groupId, TmdbTitleKey key, CollectDeadline deadline) {
    if (groupId == null) {
      return CowatchTitleWriter.AppliedGroup.NONE;
    }
    EpisodeGroup group =
        tmdbTvClient
            .fetchEpisodeGroup(groupId, deadline)
            .filter(found -> belongsTo(found, key.tmdbId()))
            .orElseThrow(
                () ->
                    CowatchException.tmdbUnavailable(
                        "TMDB tv/episode_group/%s returned 404 — the episode group is gone from TMDB"
                            .formatted(groupId)));
    return applied(group);
  }

  /** 쓸 수 있는 그룹을 병합에 넘길 모양으로 — 못 쓰면 422 {@code tmdb-episode-group-unusable}과 {@code reason}. */
  private static CowatchTitleWriter.AppliedGroup applied(EpisodeGroup group) {
    EpisodeGroupNumbering.Evaluation evaluation = EpisodeGroupNumbering.evaluate(group);
    if (!evaluation.usable()) {
      throw CowatchException.episodeGroupUnusable(group.groupId(), evaluation.unusable().name());
    }
    return new CowatchTitleWriter.AppliedGroup(group.groupId(), group.name(), evaluation.numbers());
  }

  /** 그룹 회차의 {@code show_id}가 하나라도 다른 작품이면 그 작품의 그룹이 아니다. 값이 없는 회차는 보지 않는다(§6.1). */
  private static boolean belongsTo(EpisodeGroup group, long tmdbId) {
    return group.parts().stream()
        .flatMap(part -> part.episodes().stream())
        .allMatch(episode -> episode.showId() == null || episode.showId() == tmdbId);
  }

  /**
   * TMDB 에피소드 그룹 후보(#28) — 그룹 목록 한 번과 그룹마다 상세 한 번. 그룹마다 쓸 수 있는지·매길 시즌별 화수·그룹에 없는 저장 회차 수를 준다(§5.6
   * 1·2항). 쓰지 않고 {@code last_*}도 바꾸지 않는다.
   */
  public TmdbEpisodeGroupsResult tmdbEpisodeGroups(long cowatchTitleId) {
    Snapshot snapshot = reader.snapshot(cowatchTitleId);
    requireTv(snapshot);
    long tmdbId = snapshot.title().getTmdbId();
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    List<EpisodeGroupSummary> summaries = tmdbTvClient.fetchEpisodeGroups(tmdbId, deadline);
    List<EpisodeNumber> stored =
        snapshot.episodes().stream()
            .map(EpisodeNumbering::tmdbOf)
            .filter(Objects::nonNull)
            .toList();
    List<TmdbEpisodeGroupsResult.Group> groups = new ArrayList<>();
    for (EpisodeGroupSummary summary : summaries) {
      EpisodeGroup group =
          tmdbTvClient
              .fetchEpisodeGroup(summary.groupId(), deadline)
              .orElseThrow(
                  () ->
                      CowatchException.tmdbUnavailable(
                          "TMDB tv/episode_group/%s returned 404 though it is listed"
                              .formatted(summary.groupId())));
      EpisodeGroupNumbering.Evaluation evaluation = EpisodeGroupNumbering.evaluate(group);
      groups.add(
          new TmdbEpisodeGroupsResult.Group(
              summary.groupId(),
              Objects.requireNonNullElse(
                  summary.name(), Objects.requireNonNullElse(group.name(), summary.groupId())),
              summary.type() != 0 ? summary.type() : group.type(),
              evaluation.usable(),
              evaluation.usable() ? null : evaluation.unusable().name(),
              evaluation.seasons().stream()
                  .map(
                      season ->
                          new TmdbEpisodeGroupsResult.Season(
                              season.seasonNumber(), season.episodeCount()))
                  .toList(),
              (int)
                  stored.stream().filter(number -> !evaluation.listed().contains(number)).count()));
    }
    deadline.requireOpen();
    return new TmdbEpisodeGroupsResult(snapshot.title().getTmdbEpisodeGroupId(), groups);
  }

  /**
   * 그룹 정하기·풀기(#29) — TMDB 작품과 고른 그룹을 받아 다시 받기와 같은 병합으로 바로 저장한다(LD-19). 실패(TMDB·마감·그룹 없음·쓸 수
   * 없음·겹침)하면 그룹도 {@code last_*}도 그대로이고 이력이 없다.
   *
   * <p>검사 순서(§3.2): 본문 400 → 작품 404 → 영화 409 → TMDB 502·504 → 그룹 404 → 쓸 수 없음 422 → 잠근 뒤 겹침 409.
   */
  public TmdbRefreshResult selectEpisodeGroup(SelectEpisodeGroupCommand command) {
    String groupId = CowatchRequestValidator.groupIdBody(command.groupId());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    requireTv(snapshot);
    TmdbTitleKey key = keyOf(snapshot);
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    Show show;
    try {
      show = fetchTitle(key, deadline);
    } catch (CowatchException exception) {
      throw exception.getErrorCode() == ErrorCode.NOT_FOUND ? titleGone(key) : exception;
    }
    CowatchTitleWriter.AppliedGroup group = CowatchTitleWriter.AppliedGroup.NONE;
    if (groupId != null) {
      EpisodeGroup found =
          tmdbTvClient
              .fetchEpisodeGroup(groupId, deadline)
              .filter(candidate -> belongsTo(candidate, key.tmdbId()))
              .orElseThrow(() -> CowatchException.episodeGroupNotFound(groupId, key.tmdbId()));
      group = applied(found);
    }
    deadline.requireOpen();
    CowatchTitleWriter.TmdbRefreshOutcome outcome =
        writer.selectEpisodeGroup(
            titleId,
            show,
            group,
            TmdbMerge.koreanToday(clock),
            clock.instant(),
            command.actorName());
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.EPISODE_GROUP_UPDATE,
        titleId,
        outcome.label(),
        outcome.auditDetail());
    return new TmdbRefreshResult(withRegistration(outcome.result()), outcome.summary());
  }

  /** 그룹·번호 고치기·회차 추가·지우기는 TV 작품만 된다 — 영화면 TMDB를 부르기 전에 409(SD-32). */
  private static void requireTv(Snapshot snapshot) {
    if (snapshot.title().getKind() == TitleKind.MOVIE) {
      throw CowatchException.titleIsMovie(snapshot.title().getId());
    }
  }

  /**
   * TMDB 배경 목록(#27) — 언어 없는 배경만 TMDB 순서대로, 대표 배경({@code backdrop_path})이 그 안에 있으면 첫 자리로(SD-34,
   * LD-12). 첫 장이 화면이 만드는 기본 포스터의 원본이다(LD-11).
   *
   * <p>쓰기·이력이 없고 {@code last_*}도 바꾸지 않는다. TMDB 404를 포함한 실패는 502 {@code tmdb-unavailable}, 마감은 504다.
   */
  public TmdbBackdropsResult tmdbBackdrops(long cowatchTitleId) {
    TmdbTitleKey key = reader.tmdbKey(cowatchTitleId);
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    TmdbTvClient.Backdrops fetched = tmdbTvClient.fetchBackdrops(key, deadline);
    deadline.requireOpen();
    return new TmdbBackdropsResult(
        orderBackdrops(fetched).stream()
            .map(
                image ->
                    new TmdbBackdropsResult.Backdrop(
                        image.filePath(),
                        image.width(),
                        image.height(),
                        TmdbImages.url("original", image.filePath()),
                        TmdbImages.url("w300", image.filePath())))
            .toList());
  }

  /** {@code iso_639_1}이 null인 배경만 TMDB 순서로 두고, 대표 배경과 같은 {@code file_path}를 첫 자리로 옮긴다(§3.5). */
  static List<TmdbTvClient.BackdropImage> orderBackdrops(TmdbTvClient.Backdrops fetched) {
    List<TmdbTvClient.BackdropImage> neutral =
        new ArrayList<>(
            fetched.images().stream().filter(image -> image.language() == null).toList());
    if (fetched.backdropPath() != null) {
      for (int index = 0; index < neutral.size(); index++) {
        if (fetched.backdropPath().equals(neutral.get(index).filePath())) {
          neutral.addFirst(neutral.remove(index));
          break;
        }
      }
    }
    return neutral;
  }

  // ─────────────────────────── 넷플릭스 ───────────────────────────

  /**
   * Wikidata 짝 — 그 작품 종류의 속성으로 묻는다(TV {@code P4983}·영화 {@code P4947}). 실패는 200과 빈 짝·{@code
   * FAILED}다(FR-2).
   */
  public NetflixCandidatesResult netflixCandidates(long cowatchTitleId) {
    Snapshot snapshot = reader.snapshot(cowatchTitleId);
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    TmdbTitleKey key = keyOf(snapshot);
    NetflixPairs pairs = wikidataClient.netflixIdsByTmdb(List.of(key), deadline);
    deadline.requireOpen();
    return new NetflixCandidatesResult(pairs.netflixIdsOf(key), pairs.status());
  }

  /** 넷플릭스 {@code Videos} 쿼리 ID·버전 — 화면이 확장 요청에 싣는다(LD-4). 쿼리가 만료되면 설정만 바꿔 재기동하고 확장은 다시 설치하지 않는다. */
  public NetflixConfigResult netflixConfig() {
    return new NetflixConfigResult(
        netflixProperties.videosQueryId(), netflixProperties.videosQueryVersion());
  }

  /**
   * 미리 모으기 — 확장이 모은 결과를 §5.3으로 끼웠을 때의 개수만 계산하고 쓰지 않는다. 화면은 이 {@code collected}를 들고 있다가 끼우기에 그대로
   * 올린다(LD-3).
   */
  public NetflixPreviewResult netflixPreview(NetflixPreviewQuery query) {
    CollectedTitle collected = ExtensionUploadValidator.collectedTitle(query.collected());
    ExtensionUploadValidator.extensionVersion(query.extensionVersion());
    long netflixTitleId = collected.netflixTitleId();
    Snapshot snapshot = reader.snapshot(query.cowatchTitleId());
    ExtensionUploadValidator.requireKindShape(snapshot.title().getKind(), collected);
    if (snapshot.attachedByNetflixId(netflixTitleId).isPresent()) {
      throw CowatchException.netflixTitleAlreadyAttached(netflixTitleId);
    }

    List<String> videoIds = collected.videoIds().stream().map(String::valueOf).toList();
    List<Slot> slots = snapshot.slots(Provider.NETFLIX);
    FillPlan plan =
        OttMerge.planFill(
            slots,
            videoIds,
            reader.videoIdsUsedByOtherTitles(query.cowatchTitleId(), Provider.NETFLIX, videoIds),
            0);
    // 작품명이 없으면 ID로 만든 이름을 보이되, 대조는 원래 값으로 한다 — 견줄 이름이 없으면 경고도 없다(§2).
    return new NetflixPreviewResult(
        netflixTitleId,
        Objects.requireNonNullElse(
            collected.title(), CowatchTitleAssembler.netflixLabel(netflixTitleId)),
        titleMismatch(collected.title(), snapshot),
        collected.episodes().stream()
            .map(
                episode ->
                    new NetflixPreviewResult.Episode(
                        episode.videoId(), episode.seasonName(), episode.number(), episode.title()))
            .toList(),
        OttMerge.fillableCount(slots),
        plan.leftovers().size(),
        plan.inUseSkipped());
  }

  /**
   * 붙이고 끼우기 — 미리 모으기 때 확장이 모은 결과를 그대로 받아 끼운다(LD-3). 이미 붙은 작품이면 잠그기 전에 409, 잠근 뒤 경합은 인덱스 이름으로
   * 409다(케이스 63).
   */
  public NetflixCollectResult attach(AttachNetflixTitleCommand command) {
    CollectedTitle collected = ExtensionUploadValidator.collectedTitle(command.collected());
    FoundBy foundBy = foundBy(command.foundBy());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long netflixTitleId = collected.netflixTitleId();
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    ExtensionUploadValidator.requireKindShape(snapshot.title().getKind(), collected);
    if (snapshot.attachedByNetflixId(netflixTitleId).isPresent()) {
      throw CowatchException.netflixTitleAlreadyAttached(netflixTitleId);
    }
    boolean mismatch = titleMismatch(collected.title(), snapshot);

    CowatchTitleWriter.OttOutcome outcome;
    try {
      outcome =
          writer.attach(
              titleId, netflixTitleId, foundBy, mismatch, collected.videoIds(), clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.NETFLIX, Long.toString(netflixTitleId));
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("netflixTitleId", netflixTitleId);
    detail.put("foundBy", foundBy.name());
    detail.put("titleMismatch", mismatch);
    detail.putAll(summaryDetail(outcome.summary()));
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.NETFLIX_ATTACH,
        titleId,
        outcome.label(),
        withCollector(detail, extensionVersion));
    return new NetflixCollectResult(
        withRegistration(outcome.result()), outcome.summary(), episodeTitles(List.of(collected)));
  }

  /**
   * 넷플릭스 다시 수집 — 확장이 붙은 작품마다 모은 결과와 직접 링크 답을 한 트랜잭션에서 합친다(§3.6·§5.3).
   *
   * <p>지금 붙은 작품이 하나라도 {@code collected}에 없으면 400이다. 붙지 않은 작품은 무시한다(올리기 전에 뗀 작품, 케이스 155). 붙은 작품이
   * 없으면 200과 빈 {@code summary}이며 쓰기·이력이 없다(케이스 76). 이 검사 뒤·잠금 전에 붙은 작품이 전부 떼어져도 같다.
   */
  public NetflixCollectResult netflixRefresh(RefreshNetflixCommand command) {
    List<CollectedTitle> uploaded = ExtensionUploadValidator.collectedTitles(command.collected());
    Map<Long, ManualCheck> manualChecks =
        ExtensionUploadValidator.manualChecks(command.manualChecks());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    ExtensionUploadValidator.requireKindShape(snapshot.title().getKind(), uploaded);
    if (snapshot.attached(Provider.NETFLIX).isEmpty()) {
      CowatchTitleResult current = reader.detail(titleId);
      return new NetflixCollectResult(
          withRegistration(current), NetflixCollectResult.Summary.empty(), List.of());
    }

    Map<Long, CollectedTitle> byNetflixId = new HashMap<>();
    uploaded.forEach(collected -> byNetflixId.put(collected.netflixTitleId(), collected));
    Map<Long, Collected> collectedByRef = new LinkedHashMap<>();
    for (CowatchOttTitle attached : snapshot.attached(Provider.NETFLIX)) {
      CollectedTitle collected = byNetflixId.get(attached.netflixTitleId());
      if (collected == null) {
        throw CowatchException.invalidRequest(
            "collected must include every attached netflix title (missing %d)"
                .formatted(attached.netflixTitleId()));
      }
      collectedByRef.put(attached.getId(), Collected.netflix(collected.videoIds(), manualChecks));
    }

    CowatchTitleWriter.OttOutcome outcome;
    try {
      outcome =
          writer.refresh(
              titleId, Provider.NETFLIX, collectedByRef, clock.instant(), command.actorName());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.NETFLIX, null);
    }
    if (!outcome.changed()) {
      return new NetflixCollectResult(
          withRegistration(outcome.result()), outcome.summary(), List.of());
    }
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.NETFLIX_REFRESH,
        titleId,
        outcome.label(),
        withCollector(summaryDetail(outcome.summary()), extensionVersion));
    return new NetflixCollectResult(
        withRegistration(outcome.result()), outcome.summary(), episodeTitles(uploaded));
  }

  /**
   * 다시 수집 실패 보고 — 어드민 확장이 붙은 작품을 모으다 실패하면 화면이 알린다. {@code last_*}와 실패 줄만 남기고 회차·링크·공개는 그대로다(SD-8,
   * LD-10).
   *
   * <p>검사 순서: 본문 400 → 작품 404 → 붙은 작품 없음 400 → 보고한 작품이 붙어 있지 않음 400. 실패 줄 {@code detail}에는 {@code
   * netflixTitleId}·{@code reason}(있을 때)과 확장 출처가 붙는다.
   */
  public CowatchTitleResult reportRefreshFailure(ReportNetflixRefreshFailureCommand command) {
    RefreshFailure failure =
        ExtensionUploadValidator.refreshFailure(
            command.code(), command.reason(), command.netflixTitleId());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    if (snapshot.attached(Provider.NETFLIX).isEmpty()) {
      throw CowatchException.invalidRequest("no netflix title is attached");
    }
    if (failure.netflixTitleId() != null
        && snapshot.attachedByNetflixId(failure.netflixTitleId()).isEmpty()) {
      throw CowatchException.invalidRequest(
          "netflixTitleId %d is not attached".formatted(failure.netflixTitleId()));
    }

    Map<String, Object> extra = new LinkedHashMap<>();
    if (failure.netflixTitleId() != null) {
      extra.put("netflixTitleId", failure.netflixTitleId());
    }
    if (failure.reason() != null) {
      extra.put("reason", failure.reason().name());
    }
    recordOttFailure(
        titleId,
        Provider.NETFLIX,
        failure.code(),
        failure.message(),
        command.actorName(),
        CowatchAuditActions.NETFLIX_REFRESH,
        withCollector(extra, extensionVersion));
    return withRegistration(reader.detail(titleId));
  }

  /**
   * 링크 직접 넣기 — 소속 작품은 확장이 확인해 올린 값이다(§3.6). 그 칸의 지금 자동 링크 ID나 사라진 링크 ID와 같으면 소속 작품 없이 출처 그대로 직접 링크로
   * 쓴다. 지금 직접 링크와 같으면 무변경이다.
   *
   * <p>검사 순서: 본문 400 → 회차 404 → 붙은 작품 없음 422 → (자동·사라진 링크 ID가 아니면) 소속 작품 없음 400·칸 참 409 → 다른 칸·다른
   * 같이보기 작품이 쓰는 ID 409 → 붙지 않은 소속 작품 422.
   */
  public CowatchTitleResult setNetflixLink(SetNetflixLinkCommand command) {
    long videoId = ExtensionUploadValidator.videoId(command.netflixVideoId(), "netflixVideoId");
    Long owner =
        ExtensionUploadValidator.optionalTitleId(
            command.ownerNetflixTitleId(), "ownerNetflixTitleId");
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    snapshot
        .episode(command.cowatchEpisodeId())
        .orElseThrow(() -> CowatchException.episodeNotFound(titleId, command.cowatchEpisodeId()));
    if (snapshot.attached(Provider.NETFLIX).isEmpty()) {
      throw CowatchException.netflixInputRejected(
          NetflixRejectReason.NO_ATTACHED_TITLE, null, "no netflix title is attached");
    }

    // 그 칸의 지금 자동 링크 ID나 사라진 링크 ID(자동·직접)면 소속 작품 없이 출처 그대로 쓴다.
    String code = Long.toString(videoId);
    List<Slot> slots = snapshot.slots(Provider.NETFLIX);
    Slot slot =
        slots.stream()
            .filter(candidate -> candidate.episode().getId() == command.cowatchEpisodeId())
            .findFirst()
            .orElseThrow();
    CowatchEpisodeLink link = slot.link();
    boolean ownAutoLink =
        link != null && link.getLinkSource() == LinkSource.AUTO && code.equals(link.getVideoId());
    boolean ownGoneLink = slot.isGone() && code.equals(link.getGoneVideoId());
    boolean ownerless = ownAutoLink || ownGoneLink;
    if (!ownerless) {
      if (owner == null) {
        throw CowatchException.invalidRequest(
            "ownerNetflixTitleId is required unless netflixVideoId is the episode's auto or gone link");
      }
      if (slot.videoId() != null && !code.equals(slot.videoId())) {
        throw CowatchException.netflixEpisodeInUse("the target episode already has a link");
      }
    }
    boolean usedElsewhere =
        slots.stream().anyMatch(other -> other != slot && code.equals(other.videoId()));
    if (usedElsewhere
        || !reader.videoIdsUsedByOtherTitles(titleId, Provider.NETFLIX, List.of(code)).isEmpty()) {
      throw CowatchException.netflixEpisodeInUse("the netflix episode is already linked");
    }
    if (!ownerless && snapshot.attachedByNetflixId(owner).isEmpty()) {
      throw CowatchException.netflixInputRejected(
          NetflixRejectReason.OTHER_TITLE, null, "the episode belongs to another title");
    }

    CowatchTitleWriter.WriteOutcome outcome;
    try {
      outcome =
          writer.setManualLink(
              titleId,
              command.cowatchEpisodeId(),
              Provider.NETFLIX,
              code,
              ownerless ? null : Long.toString(owner),
              Media.NONE,
              clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.NETFLIX, null);
    }
    if (outcome.changed()) {
      auditTrail.succeeded(
          command.actorName(),
          CowatchAuditActions.LINK_SET,
          titleId,
          outcome.label(),
          withCollector(outcome.auditDetail(), extensionVersion));
    }
    return withRegistration(outcome.result());
  }

  // ─────────────────────────── 내부 ───────────────────────────

  private static TmdbTitleKey keyOf(Snapshot snapshot) {
    return new TmdbTitleKey(snapshot.title().getKind(), snapshot.title().getTmdbId());
  }

  /** 실패 표시를 남기는 외부 실패 — TMDB 502·504. */
  private static boolean isCollectFailure(CowatchException exception) {
    ErrorCode code = exception.getErrorCode();
    return code == ErrorCode.TMDB_UNAVAILABLE || code == ErrorCode.COLLECT_TIMEOUT;
  }

  /**
   * 짧은 트랜잭션으로 {@code last_*} → 커밋 → 이력(§5.4). 그사이 지워졌으면 404가 대신 나간다. TMDB 다시 받기 실패와 넷플릭스 다시 수집 실패
   * 보고(#23)가 같이 쓴다.
   */
  private void recordRefreshFailure(
      long titleId,
      CollectStage stage,
      String code,
      String message,
      String actorName,
      String action,
      Map<String, Object> extra) {
    String label = writer.recordFailure(titleId, stage, code, message, clock.instant(), actorName);
    auditTrail.failed(actorName, action, titleId, label, stage.name(), code, extra);
  }

  /**
   * OTT 다시 수집 실패 보고 — 짧은 트랜잭션으로 그 OTT 상태 행 → 커밋 → 이력(SPEC-FDH-409-admin §5.4·§5.7). 넷플릭스 #23과 TVING
   * T5가 같이 쓴다.
   */
  void recordOttFailure(
      long titleId,
      Provider provider,
      String code,
      String message,
      String actorName,
      String action,
      Map<String, Object> extra) {
    String label =
        writer.recordOttFailure(titleId, provider, code, message, clock.instant(), actorName);
    auditTrail.failed(actorName, action, titleId, label, provider.name(), code, extra);
  }

  CowatchTitleResult withRegistration(CowatchTitleResult result) {
    if (result.anime() == null) {
      return result;
    }
    return result.withRegistrationTmdbId(animeReader.registrationTmdbId(result.anime().animeId()));
  }

  private boolean titleMismatch(String netflixTitle, Snapshot snapshot) {
    if (netflixTitle == null) {
      return false;
    }
    return !reader.sameNormalizedTitle(
        netflixTitle, snapshot.title().getTitleKo(), snapshot.title().getTitleEn());
  }

  private static FoundBy foundBy(String raw) {
    if ("WIKIDATA".equals(raw)) {
      return FoundBy.WIKIDATA;
    }
    if ("MANUAL".equals(raw)) {
      return FoundBy.MANUAL;
    }
    throw CowatchException.invalidRequest("foundBy must be WIKIDATA or MANUAL");
  }

  /** 대조용 회차 제목 — 올린 회차 중 제목이 있는 것(§3.5). 저장하지 않는다. */
  private static List<EpisodeTitle> episodeTitles(List<CollectedTitle> collected) {
    return collected.stream()
        .flatMap(title -> title.episodes().stream())
        .filter(episode -> episode.title() != null)
        .map(episode -> new EpisodeTitle(episode.videoId(), episode.title()))
        .toList();
  }

  /** 올린 본문으로 쓴 줄의 출처 — 어드민 확장과 그 버전(§3.7). */
  private static Map<String, Object> withCollector(
      Map<String, Object> detail, String extensionVersion) {
    Map<String, Object> marked = new LinkedHashMap<>(detail);
    marked.put("collector", COLLECTOR_EXTENSION);
    marked.put("extensionVersion", extensionVersion);
    return marked;
  }

  private static Map<String, Object> summaryDetail(NetflixCollectResult.Summary summary) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("linked", summary.linked());
    detail.put("gone", summary.gone());
    detail.put("returned", summary.returned());
    detail.put("leftover", summary.leftover());
    detail.put("inUseSkipped", summary.inUseSkipped());
    return detail;
  }

  /** 위반은 제약 이름으로 읽는다(큐레이션 선례). */
  static boolean violates(DataIntegrityViolationException exception, String constraintName) {
    return OttWriteConflicts.violates(exception, constraintName);
  }
}
