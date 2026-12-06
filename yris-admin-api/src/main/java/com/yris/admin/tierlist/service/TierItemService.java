package com.yris.admin.tierlist.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.image.CoverImageValidator;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import com.yris.admin.common.image.TmdbImages;
import com.yris.admin.cowatch.service.CollectDeadline;
import com.yris.admin.cowatch.service.TmdbTvClient;
import com.yris.admin.cowatch.service.TmdbTvClient.SearchItem;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.AnimeRepository.DisplayTitleRow;
import com.yris.admin.crossdb.core.repository.AnimeRepository.ExposureRow;
import com.yris.admin.crossdb.cowatch.entity.TierItem;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.repository.TierItemRepository;
import com.yris.admin.crossdb.cowatch.repository.TierItemRepository.StatusCount;
import com.yris.admin.tierlist.dto.interdomain.command.CreateTierItemCommand;
import com.yris.admin.tierlist.dto.interdomain.command.UpdateTierItemCommand;
import com.yris.admin.tierlist.dto.interdomain.result.TierItemPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierItemResult;
import com.yris.admin.tierlist.dto.interdomain.result.TmdbPosterListResult;
import com.yris.admin.tierlist.exception.TierListException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 작품 풀 흐름 — 목록·추가·고치기·삭제·순서·포스터·TMDB 포스터 후보.
 *
 * <p>트랜잭션은 {@link TierListWriter}가 지고, 저장소 업로드·{@code yris_core} 읽기는 그 밖에서 끝내며, 감사 기록은 커밋 뒤 여기서
 * 남긴다. 바뀐 것이 없으면 감사 기록도 없다.
 *
 * <p>가이드 작품을 참조해 추가하면 그 작품 커버 키를 포스터로 <strong>그대로</strong> 가리킨다. 복사하지 않는 것은 어드민 태스크 역할에 {@code
 * s3:GetObject}가 없어 서버 쪽 복사가 운영에서 거절되기 때문이다. 키가 내용 해시이고 콘텐츠 이미지 객체를 지우는 경로가 없어(삭제 권한·수명주기 규칙 없음)
 * 가이드 커버를 바꿔도 이 포스터는 그대로다.
 */
@Service
public class TierItemService {

  /** TV·영화 이름 결과를 섞는 순서 — 같이보기 작품 후보와 같다. 안정 정렬이라 같으면 TV 먼저, 같은 종류 안은 TMDB 순서다. */
  private static final Comparator<SearchItem> BY_POPULARITY =
      Comparator.comparingDouble(SearchItem::popularity).reversed();

  private static final String TARGET_TYPE = "tier_item";

  private final TierItemRepository itemRepository;
  private final TierListWriter writer;
  private final AnimeRepository animeRepository;
  private final AssetUrlAssembler assetUrls;
  private final ImageStore imageStore;
  private final TmdbTvClient tmdbTvClient;
  private final AuditRecorder auditRecorder;
  private final Clock clock;

  public TierItemService(
      TierItemRepository itemRepository,
      TierListWriter writer,
      AnimeRepository animeRepository,
      AssetUrlAssembler assetUrls,
      ImageStore imageStore,
      TmdbTvClient tmdbTvClient,
      AuditRecorder auditRecorder,
      Clock clock) {
    this.itemRepository = itemRepository;
    this.writer = writer;
    this.animeRepository = animeRepository;
    this.assetUrls = assetUrls;
    this.imageStore = imageStore;
    this.tmdbTvClient = tmdbTvClient;
    this.auditRecorder = auditRecorder;
    this.clock = clock;
  }

  /** 목록 — 작품 풀 순서. {@code total}은 상태·검색어를, {@code counts}는 검색어만 건다. */
  public TierItemPageResult list(
      String rawStatus, String rawQuery, String rawPage, String rawSize) {
    TierItem.Status status =
        TierListRequestValidator.optionalStatusQuery(rawStatus, TierListWriter.LIVE);
    String search = TierListRequestValidator.optionalSearch(rawQuery, "q");
    int page = TierListRequestValidator.page(rawPage);
    int size = TierListRequestValidator.size(rawSize);

    String pattern = search == null ? null : TierListRequestValidator.containsPattern(search);
    Page<TierItem> items =
        itemRepository.findPage(
            status == null ? TierListWriter.LIVE : List.of(status),
            pattern,
            PageRequest.of(page - 1, size));
    Map<TierItem.Status, Long> byStatus =
        itemRepository.countByStatus(TierListWriter.LIVE, pattern).stream()
            .collect(Collectors.toMap(StatusCount::getStatus, StatusCount::getCount));
    long active = byStatus.getOrDefault(TierItem.Status.ACTIVE, 0L);
    long archived = byStatus.getOrDefault(TierItem.Status.ARCHIVED, 0L);

    Map<Long, String> animeTitles = animeTitles(items.getContent());
    return new TierItemPageResult(
        items.getContent().stream().map(item -> result(item, animeTitles)).toList(),
        items.getTotalElements(),
        new TierItemPageResult.Counts(active + archived, active, archived));
  }

  /** 추가 — 맨 뒤 ACTIVE. 가이드 작품을 참조하면 그 커버 키를 포스터로 쓴다. */
  public TierItemResult create(CreateTierItemCommand command) {
    String title =
        TierListRequestValidator.title(command.title(), TierListRequestValidator.MAX_TITLE_LENGTH);
    Long animeId = TierListRequestValidator.optionalPositiveLong(command.animeId(), "animeId");
    Integer firstAiredYear =
        TierListRequestValidator.optionalFirstAiredYear(command.firstAiredYear());
    Integer firstAiredQuarter =
        TierListRequestValidator.optionalFirstAiredQuarter(command.firstAiredQuarter());
    Integer popularity = TierListRequestValidator.optionalPopularity(command.popularity());
    String posterAssetKey = null;
    if (animeId != null) {
      ExposureRow anime =
          animeRepository.findExposuresByIds(List.of(animeId)).stream()
              .findFirst()
              .orElseThrow(() -> TierListException.animeNotFound(animeId));
      posterAssetKey = anime.getCoverAssetKey();
    }
    TierItem item =
        writer.create(
            title,
            animeId,
            posterAssetKey,
            firstAiredYear,
            firstAiredQuarter,
            popularity,
            clock.instant());

    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("title", title);
    detail.put("animeId", animeId);
    detail.put("posterAssetKey", posterAssetKey);
    detail.put("firstAiredYear", firstAiredYear);
    detail.put("firstAiredQuarter", firstAiredQuarter);
    detail.put("popularity", popularity);
    record(command.actorName(), "tier_item.create", item, detail);
    return result(item, animeTitles(List.of(item)));
  }

  /** 고치기 — 온 칸만. 아무 칸도 없으면 400이다(칸 이름이 틀린 요청이 조용히 무변경으로 끝나지 않게). */
  public TierItemResult update(UpdateTierItemCommand command) {
    String title =
        command.title() == null
            ? null
            : TierListRequestValidator.title(
                command.title(), TierListRequestValidator.MAX_TITLE_LENGTH);
    TierItem.Status status = null;
    if (command.status() != null) {
      status =
          TierListWriter.LIVE.stream()
              .filter(value -> value.name().equals(command.status()))
              .findFirst()
              .orElseThrow(
                  () -> TierListException.invalidRequest("status must be ACTIVE or ARCHIVED"));
    }
    Integer firstAiredYear =
        TierListRequestValidator.optionalFirstAiredYear(command.firstAiredYear());
    Integer firstAiredQuarter =
        TierListRequestValidator.optionalFirstAiredQuarter(command.firstAiredQuarter());
    Integer popularity = TierListRequestValidator.optionalPopularity(command.popularity());
    if (title == null
        && status == null
        && firstAiredYear == null
        && firstAiredQuarter == null
        && popularity == null) {
      throw TierListException.invalidRequest(
          "title, status, firstAiredYear, firstAiredQuarter or popularity is required");
    }
    TierListWriter.ItemUpdate update =
        writer.update(
            command.itemId(),
            title,
            status,
            firstAiredYear,
            firstAiredQuarter,
            popularity,
            clock.instant());
    if (!update.changes().isEmpty()) {
      record(command.actorName(), "tier_item.update", update.item(), update.changes());
    }
    return result(update.item(), animeTitles(List.of(update.item())));
  }

  /** 삭제 — DELETED 표시. 다시 지우면 404다. */
  public void delete(long itemId, String actorName) {
    TierItem item = writer.delete(itemId, clock.instant());
    record(actorName, "tier_item.delete", item, Map.of());
  }

  /** 순서 — DELETED 아닌 작품 전부를 새 순서로. 자리가 하나도 안 바뀌면 감사 기록이 없다. */
  public void reorder(JsonNode rawItemIds, String actorName) {
    List<Long> itemIds = TierListRequestValidator.positiveLongs(rawItemIds, "itemIds");
    int moved = writer.reorder(itemIds, clock.instant());
    if (moved > 0) {
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("itemCount", itemIds.size());
      detail.put("moved", moved);
      auditRecorder.record(
          new RecordAuditCommand(
              actorName, "tier_item.reorder", TARGET_TYPE, null, "작품 풀 순서", detail));
    }
  }

  /**
   * 포스터 올리기 — 가이드 커버와 같은 검사기로 보고(저장소를 부르지 않고 400), 없는 작품이면 올리기 전에 404, 트랜잭션 밖에서 올린 뒤 키를 쓴다.
   *
   * @return 새 포스터 주소
   */
  public String uploadPoster(long itemId, byte[] bytes, String actorName) {
    String contentType = CoverImageValidator.requireSupportedImage(bytes);
    itemRepository
        .findById(itemId)
        .filter(item -> item.getStatus() != TierItem.Status.DELETED)
        .orElseThrow(() -> TierListException.itemNotFound(itemId));
    String key;
    try {
      key = imageStore.put("tier-item/%d/poster".formatted(itemId), bytes, contentType);
    } catch (ImageStoreException exception) {
      throw TierListException.coverUploadFailed(exception.getMessage());
    }
    TierListWriter.PosterChange change = writer.changePoster(itemId, key, clock.instant());
    if (change.changed()) {
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("from", change.previousKey());
      detail.put("to", key);
      record(actorName, "tier_item.poster_upload", change.item(), Map.of("posterAssetKey", detail));
    }
    return assetUrls.absoluteOrNull(key);
  }

  /** TMDB 포스터 후보 — TV·영화 이름 검색 첫 쪽을 섞고 포스터가 있는 것만 낸다. 원본은 어드민 화면이 받아 자른다. */
  public TmdbPosterListResult tmdbPosters(String rawQuery) {
    String query = TierListRequestValidator.requiredSearch(rawQuery, "query");
    CollectDeadline deadline = CollectDeadline.startingNow(clock);
    List<SearchItem> found =
        new ArrayList<>(tmdbTvClient.searchByName(TitleKind.TV, query, deadline));
    found.addAll(tmdbTvClient.searchByName(TitleKind.MOVIE, query, deadline));
    deadline.requireOpen();
    found.sort(BY_POPULARITY);
    return new TmdbPosterListResult(
        found.stream()
            .filter(item -> item.posterPath() != null)
            .map(
                item ->
                    new TmdbPosterListResult.Poster(
                        TmdbImages.url("original", item.posterPath()),
                        TmdbImages.url("w342", item.posterPath()),
                        Objects.requireNonNullElse(
                            item.title(),
                            Objects.requireNonNullElse(
                                item.originalTitle(), "TMDB " + item.tmdbId()))))
            .toList());
  }

  /** 참조한 가이드 작품들의 표시 제목 — 한 번에 묻는다. 빈 집합은 묻지 않는다. */
  private Map<Long, String> animeTitles(List<TierItem> items) {
    Set<Long> animeIds =
        items.stream()
            .map(TierItem::getAnimeId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    return animeRepository.findDisplayTitlesByIds(animeIds).stream()
        .collect(Collectors.toMap(DisplayTitleRow::getAnimeId, DisplayTitleRow::getDisplayTitle));
  }

  private TierItemResult result(TierItem item, Map<Long, String> animeTitles) {
    return new TierItemResult(
        item.getId(),
        item.getTitle(),
        assetUrls.absoluteOrNull(item.getPosterAssetKey()),
        item.getAnimeId(),
        item.getAnimeId() == null ? null : animeTitles.get(item.getAnimeId()),
        item.getStatus().name(),
        item.getSortOrder(),
        item.getCreatedAt(),
        item.getFirstAiredYear(),
        item.getFirstAiredQuarter(),
        item.getPopularity());
  }

  private void record(String actorName, String action, TierItem item, Map<String, Object> detail) {
    auditRecorder.record(
        new RecordAuditCommand(
            actorName, action, TARGET_TYPE, item.getId(), item.getTitle(), detail));
  }
}
