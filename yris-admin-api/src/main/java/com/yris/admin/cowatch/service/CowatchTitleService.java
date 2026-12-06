package com.yris.admin.cowatch.service;

import com.yris.admin.common.image.CoverImageValidator;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import com.yris.admin.cowatch.dto.interdomain.command.AddEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeAutoRefreshCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeEpisodeNumberCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchBannerCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchCoverCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand.Link;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UploadCowatchBannerCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UploadCowatchCoverCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchTitlePageQuery;
import com.yris.admin.cowatch.dto.interdomain.query.EpisodeLinkSuggestionQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.EpisodeAddResult;
import com.yris.admin.cowatch.dto.interdomain.result.EpisodeLinkSuggestionsResult;
import com.yris.admin.cowatch.dto.interdomain.result.PublicationResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.CowatchAnimeReader.OurEpisode;
import com.yris.admin.cowatch.service.CowatchTitleReader.ListedTitle;
import com.yris.admin.cowatch.service.CowatchTitleReader.Snapshot;
import com.yris.admin.crossdb.cowatch.CowatchDatabaseNames;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * 관리 흐름 — 목록·작품 조회, 러닝타임, 번호 고치기, 회차 직접 추가·지우기, 링크 떼기, 넷플릭스 작품 떼기, 우리 회차 연결, 포스터(목록용·배너), 공개,
 * 삭제(ARCH §3).
 *
 * <p>넷플릭스를 부르지 않는다(NFR-1). 트랜잭션은 {@link CowatchTitleWriter}가 지고 이력은 커밋 뒤 여기서 남긴다. 바뀐 값이 없으면 쓰기·이력이
 * 없다(§2 공통).
 */
@Service
public class CowatchTitleService {

  private static final Comparator<ListedTitle> RECENT_FIRST =
      Comparator.comparing(
              ListedTitle::createdAt, Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
          .reversed()
          .thenComparing(listed -> listed.item().cowatchTitleId(), Comparator.reverseOrder());

  private final CowatchTitleReader reader;
  private final CowatchTitleWriter writer;
  private final CowatchAnimeReader animeReader;
  private final CowatchAuditTrail auditTrail;
  private final ImageStore imageStore;
  private final Clock clock;

  public CowatchTitleService(
      CowatchTitleReader reader,
      CowatchTitleWriter writer,
      CowatchAnimeReader animeReader,
      CowatchAuditTrail auditTrail,
      ImageStore imageStore,
      Clock clock) {
    this.reader = reader;
    this.writer = writer;
    this.animeReader = animeReader;
    this.auditTrail = auditTrail;
    this.imageStore = imageStore;
    this.clock = clock;
  }

  /** 목록 — 지우지 않은 작품을 최근 추가 순(같으면 ID 내림)으로. 작품 수십이라 전부 읽어 상태를 계산한 뒤 거르고 자른다(§3.3, SD-27). */
  public CowatchTitlePageResult list(CowatchTitlePageQuery query) {
    String rawQuery = CowatchRequestValidator.blankToNull(query.query());
    String searchText = rawQuery == null ? null : rawQuery.strip();
    if (searchText != null && searchText.length() > CowatchRequestValidator.MAX_QUERY_LENGTH) {
      throw CowatchException.invalidQuery("query must be at most 100 characters");
    }
    String status = CowatchRequestValidator.blankToNull(query.status());
    if (status != null && !CowatchStatus.isKnown(status)) {
      throw CowatchException.invalidQuery("status must be one of OK, INCOMPLETE, FAILED");
    }
    Boolean autoRefresh = CowatchRequestValidator.booleanQuery(query.autoRefresh(), "autoRefresh");
    int page = CowatchRequestValidator.page(query.page());
    int size = CowatchRequestValidator.size(query.size());

    String normalized =
        searchText == null || searchText.isEmpty() ? "" : reader.normalize(searchText);
    List<ListedTitle> matched =
        reader.listAll(normalized.isEmpty() ? null : normalized).stream()
            .filter(listed -> status == null || status.equals(listed.item().status()))
            .filter(listed -> autoRefresh == null || autoRefresh == listed.item().autoRefresh())
            .sorted(RECENT_FIRST)
            .toList();
    long from = (long) (page - 1) * size;
    List<CowatchTitlePageResult.Item> items =
        from >= matched.size()
            ? List.of()
            : matched.subList((int) from, (int) Math.min(matched.size(), from + size)).stream()
                .map(ListedTitle::item)
                .toList();
    return new CowatchTitlePageResult(items, page, size, matched.size());
  }

  /** 작품 조회. */
  public CowatchTitleResult detail(long cowatchTitleId) {
    return withRegistration(reader.detail(cowatchTitleId));
  }

  /** 러닝타임 수정 — 값은 {@code MANUAL}, null은 TMDB 값으로 되돌림(US-1.3). */
  public CowatchTitleResult updateRuntime(UpdateRuntimeCommand command) {
    Integer runtimeSec = CowatchRequestValidator.runtimeSec(command.runtimeSec());
    CowatchTitleWriter.WriteOutcome outcome =
        writer.updateRuntime(
            command.cowatchTitleId(), command.cowatchEpisodeId(), runtimeSec, clock.instant());
    return recorded(
        outcome, command.actorName(), CowatchAuditActions.RUNTIME_UPDATE, command.cowatchTitleId());
  }

  /** 링크 떼기 — 빈 칸이면 무변경·이력 없음. */
  public CowatchTitleResult clearLink(ClearNetflixLinkCommand command) {
    CowatchTitleWriter.WriteOutcome outcome =
        writer.clearLink(
            command.cowatchTitleId(),
            command.cowatchEpisodeId(),
            Provider.NETFLIX,
            clock.instant());
    return recorded(
        outcome, command.actorName(), CowatchAuditActions.LINK_CLEAR, command.cowatchTitleId());
  }

  /** 넷플릭스 작품 떼기 — 넷플릭스를 부르지 않는다(SD-26). */
  public CowatchTitleResult detach(DetachNetflixTitleCommand command) {
    CowatchTitleWriter.WriteOutcome outcome =
        writer.detach(
            command.cowatchTitleId(),
            Provider.NETFLIX,
            Long.toString(command.netflixTitleId()),
            clock.instant());
    return recorded(
        outcome, command.actorName(), CowatchAuditActions.NETFLIX_DETACH, command.cowatchTitleId());
  }

  /**
   * 연결안 — 그 우리 작품 회차마다 한 줄. M = 지우지 않은 다른 같이보기 작품이 쓴 이 우리 작품 통산 번호의 최댓값(없으면 0), 같이보기 통산 k화 ↔ 우리 통산
   * (M + k)화(SD-5). 이 작품이 이미 쓴 짝은 건너뛰지 않는다.
   */
  public EpisodeLinkSuggestionsResult suggestions(EpisodeLinkSuggestionQuery query) {
    long animeId = CowatchRequestValidator.positiveLongQuery(query.animeId(), "animeId");
    Snapshot snapshot = reader.snapshot(query.cowatchTitleId());
    if (!animeReader.animeExists(animeId)) {
      throw CowatchException.animeNotFound(animeId);
    }
    List<OurEpisode> ours = animeReader.episodes(animeId);
    Map<Long, Long> usedBy =
        reader.episodeUsesByOtherTitles(
            query.cowatchTitleId(), ours.stream().map(OurEpisode::episodeId).toList());
    int offset =
        ours.stream()
            .filter(episode -> usedBy.containsKey(episode.episodeId()))
            .mapToInt(OurEpisode::absoluteNumber)
            .max()
            .orElse(0);

    Map<Integer, Long> byCumulative = new HashMap<>();
    Map<Long, Long> currentByOurEpisode = new HashMap<>();
    for (CowatchEpisode row : snapshot.episodes()) {
      byCumulative.put(row.getCumulativeNumber(), row.getId());
      if (row.getEpisodeId() != null) {
        currentByOurEpisode.put(row.getEpisodeId(), row.getId());
      }
    }
    List<EpisodeLinkSuggestionsResult.Row> rows =
        ours.stream()
            .map(
                episode -> {
                  Long used = usedBy.get(episode.episodeId());
                  Long suggested =
                      used != null ? null : byCumulative.get(episode.absoluteNumber() - offset);
                  return new EpisodeLinkSuggestionsResult.Row(
                      episode.episodeId(),
                      episode.absoluteNumber(),
                      episode.seasonNumber(),
                      episode.episodeNumber(),
                      suggested,
                      currentByOurEpisode.get(episode.episodeId()),
                      used);
                })
            .toList();
    return new EpisodeLinkSuggestionsResult(
        new EpisodeLinkSuggestionsResult.Anime(animeId, animeReader.registrationTmdbId(animeId)),
        rows);
  }

  /**
   * 연결 저장 — 보낸 {@code links}가 이 작품 연결 전부다. 검증(§3.2) 순서: 본문 형태 400 → 우리 작품 404 → 소속 400 → 본문 중복 409
   * → 다른 같이보기 작품 409. 하나라도 어기면 아무것도 바꾸지 않는다.
   */
  public CowatchTitleResult saveEpisodeLinks(SaveEpisodeLinksCommand command) {
    reader.requireLive(command.cowatchTitleId());
    List<Link> links = command.links();
    if (links == null
        || links.stream()
            .anyMatch(
                link -> link == null || link.cowatchEpisodeId() == null || link.episodeId() == null)
        || (command.animeId() == null && !links.isEmpty())) {
      throw CowatchException.invalidRequest(
          "links must be a list of {cowatchEpisodeId, episodeId}; animeId is required with links");
    }
    Set<Long> animeEpisodeIds = Set.of();
    if (command.animeId() != null) {
      if (!animeReader.animeExists(command.animeId())) {
        throw CowatchException.animeNotFound(command.animeId());
      }
      animeEpisodeIds =
          animeReader.episodes(command.animeId()).stream()
              .map(OurEpisode::episodeId)
              .collect(Collectors.toSet());
    }
    CowatchTitleWriter.WriteOutcome outcome;
    try {
      outcome =
          writer.saveEpisodeLinks(
              command.cowatchTitleId(), command.animeId(), links, animeEpisodeIds, clock.instant());
    } catch (DataIntegrityViolationException exception) {
      if (CowatchCollectService.violates(exception, CowatchDatabaseNames.EPISODE_EPISODE_ID_KEY)) {
        throw CowatchException.episodeLinkConflict(
            "another cowatch title linked one of these episodes meanwhile");
      }
      throw exception;
    }
    return recorded(
        outcome,
        command.actorName(),
        CowatchAuditActions.EPISODE_LINKS_UPDATE,
        command.cowatchTitleId());
  }

  /**
   * 번호 고치기·되돌리기(#30) — 값이면 직접 번호({@code MANUAL}), 둘 다 null이면 자동 번호로 되돌린다(SD-36). 바꿀 값이 없으면 무변경·이력
   * 없음이다.
   */
  public CowatchTitleResult changeEpisodeNumber(ChangeEpisodeNumberCommand command) {
    EpisodeNumber number =
        CowatchRequestValidator.episodeNumberBody(
            command.seasonNumber(), command.episodeNumber(), true);
    CowatchTitleWriter.WriteOutcome outcome =
        writer.changeEpisodeNumber(
            command.cowatchTitleId(), command.cowatchEpisodeId(), number, clock.instant());
    return recorded(
        outcome,
        command.actorName(),
        CowatchAuditActions.EPISODE_NUMBER_UPDATE,
        command.cowatchTitleId());
  }

  /** 회차 직접 추가(#31) — 아무 회차도 쓰지 않는 번호에만 넣는다(SD-37). 응답에 새 회차 ID를 더한다. */
  public EpisodeAddResult addEpisode(AddEpisodeCommand command) {
    EpisodeNumber number =
        CowatchRequestValidator.episodeNumberBody(
            command.seasonNumber(), command.episodeNumber(), false);
    int runtimeSec = CowatchRequestValidator.requiredRuntimeSec(command.runtimeSec());
    String titleKo =
        CowatchRequestValidator.optionalTextBody(
            command.titleKo(), "titleKo", CowatchRequestValidator.MAX_EPISODE_TITLE_LENGTH);
    String titleEn =
        CowatchRequestValidator.optionalTextBody(
            command.titleEn(), "titleEn", CowatchRequestValidator.MAX_EPISODE_TITLE_LENGTH);
    LocalDate airDate = CowatchRequestValidator.optionalDateBody(command.airDate(), "airDate");
    CowatchTitleWriter.AddOutcome added =
        writer.addEpisode(
            command.cowatchTitleId(),
            number,
            runtimeSec,
            titleKo,
            titleEn,
            airDate,
            clock.instant());
    CowatchTitleResult result =
        recorded(
            added.outcome(),
            command.actorName(),
            CowatchAuditActions.EPISODE_ADD,
            command.cowatchTitleId());
    return new EpisodeAddResult(result, added.cowatchEpisodeId());
  }

  /** 직접 추가한 회차 지우기(#32) — TMDB 회차는 409다(SD-37). */
  public CowatchTitleResult deleteEpisode(DeleteEpisodeCommand command) {
    CowatchTitleWriter.WriteOutcome outcome =
        writer.deleteEpisode(command.cowatchTitleId(), command.cowatchEpisodeId(), clock.instant());
    return recorded(
        outcome, command.actorName(), CowatchAuditActions.EPISODE_DELETE, command.cowatchTitleId());
  }

  /** 목록용 포스터(커버) 올리기. */
  public CowatchTitleResult uploadCover(UploadCowatchCoverCommand command) {
    return uploadPoster(
        CowatchPoster.COVER, command.cowatchTitleId(), command.bytes(), command.actorName());
  }

  /** 배너용 포스터 올리기 — 커버와 같은 규칙이고 배너 칸만 바꾼다. 목록용 커버는 그대로다. */
  public CowatchTitleResult uploadBanner(UploadCowatchBannerCommand command) {
    return uploadPoster(
        CowatchPoster.BANNER, command.cowatchTitleId(), command.bytes(), command.actorName());
  }

  /** 목록용 포스터(커버) 지우기. */
  public CowatchTitleResult deleteCover(DeleteCowatchCoverCommand command) {
    return deletePoster(CowatchPoster.COVER, command.cowatchTitleId(), command.actorName());
  }

  /** 배너용 포스터 지우기 — 배너 키만 비운다. 목록용 커버는 그대로다. */
  public CowatchTitleResult deleteBanner(DeleteCowatchBannerCommand command) {
    return deletePoster(CowatchPoster.BANNER, command.cowatchTitleId(), command.actorName());
  }

  /** 공개 켜기·끄기 — 조건 없음. 켤 때 링크가 빈 회차를 알린다(SD-10). */
  public PublicationResult changePublication(ChangePublicationCommand command) {
    boolean published = CowatchRequestValidator.booleanBody(command.published(), "published");
    CowatchTitleWriter.PublicationOutcome outcome =
        writer.changePublication(command.cowatchTitleId(), published, clock.instant());
    CowatchTitleResult result =
        recorded(
            outcome.outcome(),
            command.actorName(),
            published ? CowatchAuditActions.PUBLISH : CowatchAuditActions.UNPUBLISH,
            command.cowatchTitleId());
    return new PublicationResult(result, outcome.unselectableEpisodes());
  }

  /** 정기 갱신 켜기·끄기 — 수집 상태·회차·공개는 건드리지 않는다. 영화·실패 작품도 된다(SD-40). */
  public CowatchTitleResult changeAutoRefresh(ChangeAutoRefreshCommand command) {
    boolean autoRefresh = CowatchRequestValidator.booleanBody(command.autoRefresh(), "autoRefresh");
    CowatchTitleWriter.WriteOutcome outcome =
        writer.changeAutoRefresh(command.cowatchTitleId(), autoRefresh, clock.instant());
    return recorded(
        outcome,
        command.actorName(),
        autoRefresh ? CowatchAuditActions.AUTO_REFRESH_ON : CowatchAuditActions.AUTO_REFRESH_OFF,
        command.cowatchTitleId());
  }

  /** 삭제 — 비공개만(SD-11). 빈 바디 200. */
  public void delete(DeleteCowatchTitleCommand command) {
    CowatchTitleWriter.WriteOutcome outcome =
        writer.delete(command.cowatchTitleId(), clock.instant());
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.DELETE,
        command.cowatchTitleId(),
        outcome.label(),
        outcome.auditDetail());
  }

  /**
   * 포스터 올리기 — 가이드 커버와 같은 검사기로 보고(저장소를 부르지 않고 400), 트랜잭션 밖에서 올린 뒤 그 칸의 키를 쓴다. 키가 내용 해시라 같은 바이트면 같은
   * 키이고 무변경이다.
   */
  private CowatchTitleResult uploadPoster(
      CowatchPoster poster, long cowatchTitleId, byte[] bytes, String actorName) {
    String contentType = CoverImageValidator.requireSupportedImage(bytes);
    reader.requireLive(cowatchTitleId);
    String key;
    try {
      key = imageStore.put(poster.keyStem(cowatchTitleId), bytes, contentType);
    } catch (ImageStoreException exception) {
      throw CowatchException.coverUploadFailed(exception.getMessage());
    }
    CowatchTitleWriter.WriteOutcome outcome =
        writer.changePoster(cowatchTitleId, poster, key, clock.instant());
    return recorded(outcome, actorName, poster.uploadAction(), cowatchTitleId);
  }

  /** 포스터 지우기 — 그 칸의 키만 비우고 저장소 객체는 지우지 않는다(IAM에 삭제 권한 없음). */
  private CowatchTitleResult deletePoster(
      CowatchPoster poster, long cowatchTitleId, String actorName) {
    CowatchTitleWriter.WriteOutcome outcome =
        writer.deletePoster(cowatchTitleId, poster, clock.instant());
    return recorded(outcome, actorName, poster.deleteAction(), cowatchTitleId);
  }

  private CowatchTitleResult recorded(
      CowatchTitleWriter.WriteOutcome outcome, String actorName, String action, long titleId) {
    if (outcome.changed()) {
      auditTrail.succeeded(actorName, action, titleId, outcome.label(), outcome.auditDetail());
    }
    return withRegistration(outcome.result());
  }

  private CowatchTitleResult withRegistration(CowatchTitleResult result) {
    if (result.anime() == null) {
      return result;
    }
    return result.withRegistrationTmdbId(animeReader.registrationTmdbId(result.anime().animeId()));
  }
}
