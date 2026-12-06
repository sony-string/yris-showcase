package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand.Link;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.PublicationResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbRefreshResult;
import com.yris.admin.cowatch.exception.CoupangPlayRejectReason;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.NetflixRejectReason;
import com.yris.admin.cowatch.exception.TvingRejectReason;
import com.yris.admin.cowatch.service.OttMerge.Collected;
import com.yris.admin.cowatch.service.OttMerge.FillPlan;
import com.yris.admin.cowatch.service.OttMerge.Slot;
import com.yris.admin.cowatch.service.TmdbTvClient.Show;
import com.yris.admin.crossdb.cowatch.entity.CollectStage;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.FoundBy;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.NumberSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.RuntimeSource;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.entity.TvingVersion;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeLinkRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchEpisodeRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchNetflixTitleRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchOttTitleRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleOttStatusRepository;
import com.yris.admin.crossdb.cowatch.repository.CowatchTitleRepository;
import java.io.Serial;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 같이보기 작품의 {@code yris_cowatch} 쓰기 경계 — 모든 쓰기가 여기를 지난다(§5.4).
 *
 * <p><strong>모든 쓰기는 작품 행을 먼저 잠근다</strong>({@code PESSIMISTIC_WRITE}, LD-2). 잠근 뒤 붙은 작품·칸 상태·쓰이는 ID를
 * 다시 읽고 그 최신 값 위에 합친다 — 외부 호출 몇 초 사이에 들어온 수동 쓰기가 살아남고 겹친 쓰기는 차례로 저장된다(나중 저장 우선, SD-13).
 *
 * <p>외부 호출·감사 기록은 여기 없다. 외부 호출은 트랜잭션 밖에서 끝나 있고, 기록은 커밋 뒤 흐름 빈이 남긴다({@code AuditRecorder}는 트랜잭션 안에서
 * 부르면 시끄럽게 실패한다). {@code result}는 이 트랜잭션 안에서 만든다.
 *
 * <p>작품 사이 유일 값({@code video_id}·옛 {@code netflix_video_id}·{@code episode_id})은 먼저 비우고 flush한 뒤
 * 채운다 — 유일 인덱스는 미룰 수 없다.
 *
 * <p>링크는 새 표({@code cowatch_episode_link}·{@code cowatch_ott_title})로 읽고 판정한다. 넷플릭스 쓰기는 이번 릴리스 동안 옛
 * 칸·옛 표에도 같은 값으로 쓴다(SPEC-FDH-409-admin §5.5, LD-2). TVING·쿠팡플레이는 옛 칸에 쓰지 않는다.
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager")
public class CowatchTitleWriter {

  private final CowatchTitleRepository titleRepository;
  private final CowatchOttTitleRepository ottTitleRepository;
  private final CowatchNetflixTitleRepository netflixTitleRepository;
  private final CowatchEpisodeRepository episodeRepository;
  private final CowatchEpisodeLinkRepository linkRepository;
  private final CowatchTitleOttStatusRepository statusRepository;
  private final CowatchTitleAssembler assembler;

  public CowatchTitleWriter(
      CowatchTitleRepository titleRepository,
      CowatchOttTitleRepository ottTitleRepository,
      CowatchNetflixTitleRepository netflixTitleRepository,
      CowatchEpisodeRepository episodeRepository,
      CowatchEpisodeLinkRepository linkRepository,
      CowatchTitleOttStatusRepository statusRepository,
      CowatchTitleAssembler assembler) {
    this.titleRepository = titleRepository;
    this.ottTitleRepository = ottTitleRepository;
    this.netflixTitleRepository = netflixTitleRepository;
    this.episodeRepository = episodeRepository;
    this.linkRepository = linkRepository;
    this.statusRepository = statusRepository;
    this.assembler = assembler;
  }

  /**
   * 한 번의 쓰기 결과.
   *
   * @param label 이력 {@code target_label} — 쓰기 뒤 작품명
   * @param changed 바뀐 값이 없으면 거짓 — 흐름이 이력을 남기지 않는다(§2 공통)
   * @param auditDetail 이력 {@code detail}(§3.7)
   */
  public record WriteOutcome(
      CowatchTitleResult result, String label, boolean changed, Map<String, Object> auditDetail) {}

  // ─────────────────────────── TMDB ───────────────────────────

  /** 작품 추가 결과 — 이력 재료 포함. */
  public record CreateOutcome(
      CowatchTitleResult result,
      String label,
      int episodeCount,
      int upcomingSkipped,
      int specialsSkipped) {}

  /**
   * 작품 추가 — 작품 행과 방영 회차를 한 트랜잭션에 넣는다. 같은 종류·TMDB 작품이 이미 있으면 부분 유일 인덱스가 INSERT에서 막는다.
   *
   * @param kind TV·영화 — 영화의 {@code show}는 회차 하나(시즌 1·1화)다(SD-32)
   * @param today 한국 날짜 오늘(SD-20)
   */
  public CreateOutcome create(
      TitleKind kind, Show show, LocalDate today, Instant now, String actorName) {
    episodeRepository.deferNumberChecks();
    CowatchTitle title =
        titleRepository.saveAndFlush(
            CowatchTitle.collected(
                kind,
                show.tmdbId(),
                TmdbMerge.localizedTitle(
                    show.nameKo(), show.originalName(), show.originalLanguage(), "ko"),
                TmdbMerge.localizedTitle(
                    show.nameEn(), show.originalName(), show.originalLanguage(), "en"),
                0,
                now,
                actorName));
    TmdbMerge.Result merged = TmdbMerge.merge(title.getId(), List.of(), show, today, now);
    if (merged.blocked()) {
      // TMDB 번호는 작품 안에서 겹치지 않는다 — 여기 오면 TMDB 응답이 같은 번호를 두 번 준 것이다.
      throw numberConflict(merged.conflicts());
    }
    title.countUpcoming(merged.upcomingSkipped());
    episodeRepository.saveAll(merged.created());
    episodeRepository.flush();
    return new CreateOutcome(
        current(title, merged.created()),
        CowatchTitleAssembler.label(title),
        merged.created().size(),
        merged.upcomingSkipped(),
        show.specialsCount());
  }

  /** TMDB 다시 받기·그룹 정하기 결과. */
  public record TmdbRefreshOutcome(
      CowatchTitleResult result,
      String label,
      TmdbRefreshResult.Summary summary,
      Map<String, Object> auditDetail) {}

  /**
   * 병합에 쓸 그룹(§5.6) — 다시 받기는 저장된 그룹, 그룹 정하기는 고른 그룹이다.
   *
   * @param groupId 그룹이 없으면 null
   * @param groupName TMDB 그룹 이름 — 비어 있으면 그룹 ID로 쓴다
   * @param numbers 그룹이 매긴 번호(TMDB 원래 번호 → 그룹 번호). 그룹이 없으면 null
   */
  record AppliedGroup(String groupId, String groupName, Map<EpisodeNumber, EpisodeNumber> numbers) {

    static final AppliedGroup NONE = new AppliedGroup(null, null, null);
  }

  /**
   * 다시 받기 도중 다른 어드민이 그룹을 바꿨다 — 잠근 뒤 본 그룹 ID가 TMDB 호출 전에 읽은 것과 다르다(§5.4). 이 트랜잭션은 롤백되고 흐름이 새 그룹만 다시
   * 받아 한 번 더 합친다.
   */
  static final class EpisodeGroupChangedException extends RuntimeException {

    @Serial private static final long serialVersionUID = 1L;

    private final String currentGroupId;

    EpisodeGroupChangedException(String currentGroupId) {
      super("the episode group changed during the refresh", null, false, false);
      this.currentGroupId = currentGroupId;
    }

    String currentGroupId() {
      return currentGroupId;
    }
  }

  /**
   * TMDB 다시 받기 성공 — 저장된 그룹으로 §5.2 병합, 그룹 이름 갱신, {@code last_*} 갱신.
   *
   * @param group TMDB 호출 전에 읽은 저장 그룹으로 받은 것
   * @throws EpisodeGroupChangedException 잠근 뒤 저장 그룹이 {@code group}과 다르면
   * @throws CowatchException 같이보기 번호가 겹치면 409 — 아무것도 쓰지 않는다(SD-38)
   */
  public TmdbRefreshOutcome refreshTmdb(
      long cowatchTitleId,
      Show show,
      AppliedGroup group,
      LocalDate today,
      Instant now,
      String actorName) {
    episodeRepository.deferNumberChecks();
    CowatchTitle title = lock(cowatchTitleId);
    if (!Objects.equals(title.getTmdbEpisodeGroupId(), group.groupId())) {
      throw new EpisodeGroupChangedException(title.getTmdbEpisodeGroupId());
    }
    return mergeTmdb(title, show, group, false, today, now, actorName);
  }

  /**
   * 그룹 정하기·풀기(#29) — 다시 받기와 같은 병합으로 바로 저장하고 그룹 칸을 바꾼다(LD-19). 겹치면 그룹도 그대로다.
   *
   * @param group 고른 그룹. 풀면 {@link AppliedGroup#NONE}
   * @throws CowatchException 영화면 409, 같이보기 번호가 겹치면 409
   */
  public TmdbRefreshOutcome selectEpisodeGroup(
      long cowatchTitleId,
      Show show,
      AppliedGroup group,
      LocalDate today,
      Instant now,
      String actorName) {
    episodeRepository.deferNumberChecks();
    CowatchTitle title = lock(cowatchTitleId);
    requireTv(title);
    return mergeTmdb(title, show, group, true, today, now, actorName);
  }

  private TmdbRefreshOutcome mergeTmdb(
      CowatchTitle title,
      Show show,
      AppliedGroup group,
      boolean selecting,
      LocalDate today,
      Instant now,
      String actorName) {
    long cowatchTitleId = title.getId();
    String fromKo = title.getTitleKo();
    String fromEn = title.getTitleEn();
    String fromGroupId = title.getTmdbEpisodeGroupId();
    String fromGroupName = title.getTmdbEpisodeGroupName();
    List<CowatchEpisode> rows =
        new ArrayList<>(episodeRepository.findLiveByTitleId(cowatchTitleId));
    TmdbMerge.Result merged =
        TmdbMerge.merge(cowatchTitleId, rows, show, group.numbers(), today, now);
    if (merged.blocked()) {
      throw numberConflict(merged.conflicts());
    }
    episodeRepository.saveAll(merged.created());
    rows.addAll(merged.created());

    String toKo =
        TmdbMerge.localizedTitle(show.nameKo(), show.originalName(), show.originalLanguage(), "ko");
    String toEn =
        TmdbMerge.localizedTitle(show.nameEn(), show.originalName(), show.originalLanguage(), "en");
    title.rename(toKo, toEn);
    title.countUpcoming(merged.upcomingSkipped());
    title.changeEpisodeGroup(group.groupId(), group.groupName());
    title.collectSucceeded(now, actorName);
    episodeRepository.flush();

    TmdbRefreshResult.Summary summary =
        new TmdbRefreshResult.Summary(
            merged.summary().added(), merged.summary().tmdbMissing(), merged.summary().returned());
    Map<String, Object> detail = new LinkedHashMap<>();
    if (selecting) {
      detail.put("from", groupSnapshot(fromGroupId, fromGroupName));
      detail.put(
          "to", groupSnapshot(title.getTmdbEpisodeGroupId(), title.getTmdbEpisodeGroupName()));
    }
    detail.put("added", summary.added());
    detail.put("tmdbMissing", summary.tmdbMissing());
    detail.put("returned", summary.returned());
    detail.put("renumbered", merged.renumbered());
    putChange(detail, "titleKo", fromKo, toKo);
    putChange(detail, "titleEn", fromEn, toEn);
    if (!selecting) {
      putChange(detail, "tmdbEpisodeGroupName", fromGroupName, title.getTmdbEpisodeGroupName());
    }
    return new TmdbRefreshOutcome(
        current(title, rows), CowatchTitleAssembler.label(title), summary, detail);
  }

  /**
   * 다시 받기·다시 수집 실패 기록 — 짧은 트랜잭션에서 {@code last_*}만 바꾼다(SD-8). 회차·링크·공개는 그대로다(케이스 156).
   *
   * @return 이력 {@code target_label}
   * @throws CowatchException 그사이 지워졌으면 404
   */
  public String recordFailure(
      long cowatchTitleId,
      CollectStage stage,
      String code,
      String message,
      Instant now,
      String actorName) {
    CowatchTitle title = lock(cowatchTitleId);
    title.collectFailed(stage, code, message, now, actorName);
    return CowatchTitleAssembler.label(title);
  }

  // ─────────────────────────── OTT 다시 수집 실패 ───────────────────────────

  /**
   * OTT 다시 수집 실패 보고 — 짧은 트랜잭션에서 그 OTT 상태 행만 쓴다(SPEC-FDH-409-admin §5.4·§5.7). 작품 칸은 수집 시각·수집자만 바꾸고
   * 다른 OTT 상태 행은 그대로다(SC-5).
   *
   * @return 이력 {@code target_label}
   * @throws CowatchException 그사이 지워졌으면 404
   */
  public String recordOttFailure(
      long cowatchTitleId,
      Provider provider,
      String code,
      String message,
      Instant now,
      String actorName) {
    CowatchTitle title = lock(cowatchTitleId);
    statusRepository.upsertFailed(cowatchTitleId, provider.name(), code, message, now);
    title.ottCollected(now, actorName);
    return CowatchTitleAssembler.label(title);
  }

  // ─────────────────────────── OTT 끼우기·다시 수집 ───────────────────────────

  /**
   * 끼우기·다시 수집 결과.
   *
   * @param changed 쓴 것이 없으면 거짓 — 흐름이 이력을 남기지 않는다(케이스 76)
   */
  public record OttOutcome(
      CowatchTitleResult result,
      String label,
      NetflixCollectResult.Summary summary,
      boolean changed) {}

  /**
   * 넷플릭스 붙이고 끼우기 — 붙은 행을 먼저 만들고 그 작품만 합친다. 상태 행·{@code last_*}는 건드리지 않는다. 새 표와 옛 표·옛 칸을 같은 값으로
   * 쓴다(LD-2).
   *
   * @param videoIds 미리 모으기 때 확장이 모아 화면이 그대로 올린 목록(LD-3)
   */
  public OttOutcome attach(
      long cowatchTitleId,
      long netflixTitleId,
      FoundBy foundBy,
      boolean titleMismatch,
      List<Long> videoIds,
      Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    int attachOrder = ottTitleRepository.findMaxAttachOrder(cowatchTitleId, Provider.NETFLIX) + 1;
    CowatchOttTitle attached =
        ottTitleRepository.saveAndFlush(
            CowatchOttTitle.netflix(
                cowatchTitleId, netflixTitleId, foundBy, attachOrder, titleMismatch));
    netflixTitleRepository.insertMirrorOf(attached.getId());
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    List<Slot> slots = slots(cowatchTitleId, rows, Provider.NETFLIX);
    Collected collected = Collected.netflix(videoIds, Map.of());
    FillPlan plan =
        OttMerge.fill(
            slots,
            attached,
            collected,
            usedByOtherTitles(cowatchTitleId, Provider.NETFLIX, collected.videoIds()),
            0,
            now);
    linkRepository.saveAll(OttMerge.unsaved(slots));
    title.touch(now);
    episodeRepository.flush();
    mirrorNetflix(cowatchTitleId, rows, slots, now);
    return new OttOutcome(
        current(title, rows),
        CowatchTitleAssembler.label(title),
        new NetflixCollectResult.Summary(
            plan.assignments().size(),
            List.of(),
            List.of(),
            plan.leftovers().size(),
            plan.inUseSkipped()),
        true);
  }

  /**
   * 다시 수집 성공 — 잠근 뒤에도 붙어 있는 그 OTT 작품만 붙인 순으로 합친다(케이스 155). 한 트랜잭션이다(§5.7).
   *
   * <p>잠근 뒤 붙은 작품 중 올린 것이 없는 작품이 있으면 400이다 — 그사이 다른 어드민이 붙인 작품을 빼고 합치면 그 작품의 링크가 이번 수집에서 빠진다. 잠근 뒤
   * 붙은 작품이 없으면(그사이 전부 뗐으면) 아무것도 쓰지 않는다 — 상태 행·{@code last_*}도 그대로다(케이스 76).
   *
   * <p>성공은 그 OTT 상태 행만 바꾼다 — 오류 칸을 비우고 마지막 성공 시각을 쓴다. 작품 칸은 수집 시각·수집자만 바꾼다(§5.4). 다른 OTT의 링크·상태 행은
   * 그대로다(SC-5).
   *
   * @param collectedByRef 붙은 OTT 작품 행 ID → 올린 것
   */
  public OttOutcome refresh(
      long cowatchTitleId,
      Provider provider,
      Map<Long, Collected> collectedByRef,
      Instant now,
      String actorName) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    List<CowatchOttTitle> current = attachedOf(cowatchTitleId, provider);
    if (current.isEmpty()) {
      return new OttOutcome(
          current(title, rows),
          CowatchTitleAssembler.label(title),
          NetflixCollectResult.Summary.empty(),
          false);
    }
    List<CowatchOttTitle> attached =
        current.stream().filter(row -> collectedByRef.containsKey(row.getId())).toList();
    if (attached.size() < current.size()) {
      throw CowatchException.invalidRequest(
          "collected must include every attached %s title (one was attached meanwhile)"
              .formatted(provider.name().toLowerCase(Locale.ROOT)));
    }
    List<Slot> slots = slots(cowatchTitleId, rows, provider);
    Map<CowatchEpisodeLink, String> before = new IdentityHashMap<>();
    slots.stream()
        .map(Slot::link)
        .filter(Objects::nonNull)
        .forEach(link -> before.put(link, linkState(link)));

    List<Integer> gone = OttMerge.markGone(slots, attached, collectedByRef);
    episodeRepository.flush();

    Set<String> candidates = new HashSet<>();
    collectedByRef.values().forEach(collected -> candidates.addAll(collected.videoIds()));
    collectedByRef
        .values()
        .forEach(collected -> candidates.addAll(collected.manualChecks().keySet()));
    slots.stream()
        .filter(Slot::isGone)
        .forEach(slot -> candidates.add(slot.link().getGoneVideoId()));
    Set<String> used = usedByOtherTitles(cowatchTitleId, provider, candidates);

    OttMerge.Restored restored = OttMerge.restore(slots, attached, collectedByRef, used);
    linkRepository.deleteAll(restored.removed());
    episodeRepository.flush();
    OttMerge.refreshMedia(slots, attached, collectedByRef);

    int linked = 0;
    int leftover = 0;
    int inUseSkipped = 0;
    OttMerge.StartCursor cursor = new OttMerge.StartCursor();
    for (CowatchOttTitle row : attached) {
      int start = startOf(provider, cursor, slots, row);
      FillPlan plan = OttMerge.fill(slots, row, collectedByRef.get(row.getId()), used, start, now);
      cursor.advance(start, OttMerge.lastSourceIndex(slots, row.getId()));
      linked += plan.assignments().size();
      leftover += plan.leftovers().size();
      inUseSkipped += plan.inUseSkipped();
    }
    before.forEach(
        (link, state) -> {
          if (!state.equals(linkState(link))) {
            link.touch(now);
          }
        });
    linkRepository.saveAll(OttMerge.unsaved(slots));
    episodeRepository.flush();
    statusRepository.upsertSucceeded(cowatchTitleId, provider.name(), now);
    title.ottCollected(now, actorName);
    episodeRepository.flush();
    if (provider == Provider.NETFLIX) {
      mirrorNetflix(cowatchTitleId, rows, slots, now);
    }
    return new OttOutcome(
        current(title, rows),
        CowatchTitleAssembler.label(title),
        new NetflixCollectResult.Summary(linked, gone, restored.returned(), leftover, inUseSkipped),
        true);
  }

  /**
   * TVING 붙이기 한 작품 — 검사를 마친 요청 값.
   *
   * @param startCowatchEpisodeId 어드민이 고른 시작 회차(저장값), 비었으면 null
   */
  public record TvingAttach(
      String tvingTitleId,
      String bundleCode,
      TvingVersion version,
      Long startCowatchEpisodeId,
      boolean titleMismatch,
      Collected collected) {}

  /** 붙인 TVING 작품 하나의 결과 — 이력 한 줄 재료. */
  public record TvingAttached(TvingAttach request, int linked, int leftover, int inUseSkipped) {}

  /** TVING 붙이기 결과 — 작품마다 결과를 붙인 순으로. */
  public record TvingAttachOutcome(
      CowatchTitleResult result,
      String label,
      NetflixCollectResult.Summary summary,
      List<TvingAttached> titles) {}

  /**
   * TVING 붙이기(T3) — 여러 작품을 한 트랜잭션에서 차례로 붙이고 끼운다(SPEC-FDH-409-admin §2·§5.2). 잠근 뒤 이미 붙음·판을 다시
   * 본다(§5.3). 상태 행·{@code last_*}는 건드리지 않는다.
   *
   * @throws CowatchException 잠근 뒤 이미 붙은 작품이면 409 {@code tving-title-already-attached}, 붙은 판과 다르면
   *     409 {@code tving-version-conflict}
   */
  public TvingAttachOutcome attachTving(
      long cowatchTitleId, List<TvingAttach> requests, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchOttTitle> current = attachedOf(cowatchTitleId, Provider.TVING);
    for (TvingAttach request : requests) {
      if (current.stream().anyMatch(row -> row.getExternalId().equals(request.tvingTitleId()))) {
        throw CowatchException.tvingTitleAlreadyAttached(request.tvingTitleId());
      }
    }
    TvingVersion attachedVersion = attachedVersion(current);
    if (attachedVersion != null && attachedVersion != requests.getFirst().version()) {
      throw CowatchException.tvingVersionConflict(attachedVersion.name());
    }
    List<AttachStep> steps =
        requests.stream()
            .map(
                request ->
                    new AttachStep(
                        request.startCowatchEpisodeId(),
                        request.collected(),
                        attachOrder ->
                            CowatchOttTitle.tving(
                                cowatchTitleId,
                                request.tvingTitleId(),
                                request.version(),
                                request.bundleCode(),
                                request.startCowatchEpisodeId(),
                                attachOrder,
                                request.titleMismatch())))
            .toList();
    AttachRun run = attachTitles(title, Provider.TVING, current, steps, now);
    List<TvingAttached> attachedTitles = new ArrayList<>(requests.size());
    for (int index = 0; index < requests.size(); index++) {
      AttachCounts counts = run.counts().get(index);
      attachedTitles.add(
          new TvingAttached(
              requests.get(index), counts.linked(), counts.leftover(), counts.inUseSkipped()));
    }
    return new TvingAttachOutcome(
        run.result(), run.label(), run.summary(), List.copyOf(attachedTitles));
  }

  /**
   * 쿠팡플레이 붙이기 한 작품 — 검사를 마친 요청 값. 판·묶음이 없다.
   *
   * @param startCowatchEpisodeId 어드민이 고른 시작 회차(저장값), 비었으면 null
   */
  public record CoupangPlayAttach(
      String coupangPlayTitleId,
      Long startCowatchEpisodeId,
      boolean titleMismatch,
      Collected collected) {}

  /** 붙인 쿠팡플레이 작품 하나의 결과 — 이력 한 줄 재료. */
  public record CoupangPlayAttached(
      CoupangPlayAttach request, int linked, int leftover, int inUseSkipped) {}

  /** 쿠팡플레이 붙이기 결과 — 작품마다 결과를 붙인 순으로. */
  public record CoupangPlayAttachOutcome(
      CowatchTitleResult result,
      String label,
      NetflixCollectResult.Summary summary,
      List<CoupangPlayAttached> titles) {}

  /**
   * 쿠팡플레이 붙이기 — TVING 붙이기와 같은 규칙(여러 작품을 한 트랜잭션에서 차례로 붙이고 끼운다, 시작 커서 §5.2). 잠근 뒤 이미 붙음을 다시 본다. 판이
   * 없으므로 판 검사는 없다. 상태 행·{@code last_*}는 건드리지 않는다.
   *
   * @throws CowatchException 잠근 뒤 이미 붙은 작품이면 409 {@code coupang-play-title-already-attached}
   */
  public CoupangPlayAttachOutcome attachCoupangPlay(
      long cowatchTitleId, List<CoupangPlayAttach> requests, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchOttTitle> current = attachedOf(cowatchTitleId, Provider.COUPANG_PLAY);
    for (CoupangPlayAttach request : requests) {
      if (current.stream()
          .anyMatch(row -> row.getExternalId().equals(request.coupangPlayTitleId()))) {
        throw CowatchException.coupangPlayTitleAlreadyAttached(request.coupangPlayTitleId());
      }
    }
    List<AttachStep> steps =
        requests.stream()
            .map(
                request ->
                    new AttachStep(
                        request.startCowatchEpisodeId(),
                        request.collected(),
                        attachOrder ->
                            CowatchOttTitle.coupangPlay(
                                cowatchTitleId,
                                request.coupangPlayTitleId(),
                                request.startCowatchEpisodeId(),
                                attachOrder,
                                request.titleMismatch())))
            .toList();
    AttachRun run = attachTitles(title, Provider.COUPANG_PLAY, current, steps, now);
    List<CoupangPlayAttached> attachedTitles = new ArrayList<>(requests.size());
    for (int index = 0; index < requests.size(); index++) {
      AttachCounts counts = run.counts().get(index);
      attachedTitles.add(
          new CoupangPlayAttached(
              requests.get(index), counts.linked(), counts.leftover(), counts.inUseSkipped()));
    }
    return new CoupangPlayAttachOutcome(
        run.result(), run.label(), run.summary(), List.copyOf(attachedTitles));
  }

  /**
   * 붙이기 한 작품의 공용 재료(TVING·쿠팡플레이).
   *
   * @param newRow 붙인 순서({@code attach_order}) → 저장할 OTT 작품 행
   */
  private record AttachStep(
      Long startCowatchEpisodeId, Collected collected, IntFunction<CowatchOttTitle> newRow) {}

  private record AttachCounts(int linked, int leftover, int inUseSkipped) {}

  private record AttachRun(
      CowatchTitleResult result,
      String label,
      NetflixCollectResult.Summary summary,
      List<AttachCounts> counts) {}

  /**
   * 붙이기 공용 — 잠근 작품에 붙은 작품들로 커서를 맞춘 뒤 요청 작품을 차례로 붙이고 끼운다(SPEC-FDH-409-admin §5.2). 이미 붙음·판 검사는 부르는
   * 쪽이 잠근 뒤 끝냈다.
   *
   * @param current 지금 붙은 그 OTT 작품, 붙인 순
   */
  private AttachRun attachTitles(
      CowatchTitle title,
      Provider provider,
      List<CowatchOttTitle> current,
      List<AttachStep> steps,
      Instant now) {
    long cowatchTitleId = title.getId();
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    List<Slot> slots = slots(cowatchTitleId, rows, provider);
    OttMerge.StartCursor cursor = new OttMerge.StartCursor();
    for (CowatchOttTitle row : current) {
      int start = startOf(provider, cursor, slots, row);
      cursor.advance(start, OttMerge.lastSourceIndex(slots, row.getId()));
    }
    Set<String> candidates = new HashSet<>();
    steps.forEach(step -> candidates.addAll(step.collected().videoIds()));
    Set<String> used = usedByOtherTitles(cowatchTitleId, provider, candidates);

    int attachOrder = ottTitleRepository.findMaxAttachOrder(cowatchTitleId, provider);
    List<AttachCounts> counts = new ArrayList<>(steps.size());
    int linked = 0;
    int leftover = 0;
    int inUseSkipped = 0;
    for (AttachStep step : steps) {
      attachOrder++;
      CowatchOttTitle created = ottTitleRepository.saveAndFlush(step.newRow().apply(attachOrder));
      int start = cursor.startOf(OttMerge.indexOf(slots, step.startCowatchEpisodeId()));
      FillPlan plan = OttMerge.fill(slots, created, step.collected(), used, start, now);
      cursor.advance(start, OttMerge.lastSourceIndex(slots, created.getId()));
      counts.add(
          new AttachCounts(
              plan.assignments().size(), plan.leftovers().size(), plan.inUseSkipped()));
      linked += plan.assignments().size();
      leftover += plan.leftovers().size();
      inUseSkipped += plan.inUseSkipped();
    }
    linkRepository.saveAll(OttMerge.unsaved(slots));
    title.touch(now);
    episodeRepository.flush();
    return new AttachRun(
        current(title, rows),
        CowatchTitleAssembler.label(title),
        new NetflixCollectResult.Summary(linked, List.of(), List.of(), leftover, inUseSkipped),
        List.copyOf(counts));
  }

  /**
   * OTT 작품 떼기 — 그 작품이 출처인 링크 행(자동·직접·사라짐)을 지우고 OTT 작품 행을 지운다(SD-26, SPEC-FDH-409-admin §5.6).
   * 러닝타임·연결·다른 작품의 링크는 그대로다. 그 OTT 마지막 작품이면 상태 행 오류 칸을 비운다(§5.4).
   *
   * @param externalId 넷플릭스 작품 ID(10진 문자열)·TVING 작품 코드·쿠팡플레이 작품 UUID
   */
  public WriteOutcome detach(
      long cowatchTitleId, Provider provider, String externalId, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchOttTitle> current = attachedOf(cowatchTitleId, provider);
    CowatchOttTitle attached =
        current.stream()
            .filter(row -> row.getExternalId().equals(externalId))
            .findFirst()
            .orElseThrow(() -> titleNotAttached(provider, externalId));
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    List<Slot> slots = slots(cowatchTitleId, rows, provider);
    List<Integer> cleared = new ArrayList<>();
    List<CowatchEpisodeLink> removed = new ArrayList<>();
    int autoCount = 0;
    int manualCount = 0;
    for (Slot slot : slots) {
      if (!slot.isFrom(attached.getId())) {
        continue;
      }
      if (slot.link().getLinkSource() == LinkSource.MANUAL) {
        manualCount++;
      } else {
        autoCount++;
      }
      cleared.add(slot.episode().getCumulativeNumber());
      removed.add(slot.link());
      slot.clear();
    }
    linkRepository.deleteAll(removed);
    attached.delete(now);
    if (current.size() == 1) {
      statusRepository.clearError(cowatchTitleId, provider.name());
    }
    title.touch(now);
    episodeRepository.flush();
    if (provider == Provider.NETFLIX) {
      netflixTitleRepository.findById(attached.getId()).ifPresent(legacy -> legacy.delete(now));
      mirrorNetflix(cowatchTitleId, rows, slots, now);
    }

    Map<String, Object> detail = new LinkedHashMap<>();
    switch (provider) {
      case NETFLIX -> detail.put("netflixTitleId", attached.netflixTitleId());
      case TVING -> detail.put("tvingTitleId", externalId);
      case COUPANG_PLAY -> detail.put("coupangPlayTitleId", externalId);
    }
    detail.put("cleared", cleared);
    detail.put("autoCount", autoCount);
    detail.put("manualCount", manualCount);
    return new WriteOutcome(current(title, rows), CowatchTitleAssembler.label(title), true, detail);
  }

  /**
   * 링크 직접 넣기 — 잠근 뒤 쓰이는 코드·칸을 다시 본다(넷플릭스 #14·TVING T6 같은 규칙).
   *
   * @param ownerExternalId 확장이 소속을 확인한 OTT 작품. null이면 그 칸의 지금 자동 링크 코드나 사라진 링크 코드를 직접 링크로 쓰는 것이다(출처
   *     그대로)
   * @param media 링크 행 길이·구간(TVING·쿠팡플레이, 넷플릭스는 {@link Media#NONE})
   */
  public WriteOutcome setManualLink(
      long cowatchTitleId,
      long cowatchEpisodeId,
      Provider provider,
      String videoId,
      String ownerExternalId,
      Media media,
      Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    CowatchEpisode target = episodeOf(rows, cowatchTitleId, cowatchEpisodeId);
    List<CowatchOttTitle> attached = attachedOf(cowatchTitleId, provider);
    if (attached.isEmpty()) {
      throw inputRejected(provider, "NO_ATTACHED_TITLE", "no %s title is attached");
    }
    List<Slot> slots = slots(cowatchTitleId, rows, provider);
    Slot slot = slotOf(slots, target);
    CowatchEpisodeLink link = slot.link();

    Map<String, Object> from = linkSnapshot(provider, link);
    if (link != null && link.getVideoId() != null) {
      if (!link.getVideoId().equals(videoId)) {
        throw episodeInUse(provider, "the target episode already has a link");
      }
      if (link.getLinkSource() == LinkSource.MANUAL) {
        return unchanged(title, rows);
      }
      link.link(videoId, link.getOttTitleRef(), LinkSource.MANUAL);
      link.changeMedia(media);
    } else if (link != null && link.isGone() && link.getGoneVideoId().equals(videoId)) {
      requireUnused(cowatchTitleId, provider, slots, videoId);
      link.link(videoId, link.getOttTitleRef(), LinkSource.MANUAL);
      link.changeMedia(media);
      attached.forEach(row -> row.removeLeftover(videoId));
    } else {
      requireUnused(cowatchTitleId, provider, slots, videoId);
      CowatchOttTitle source =
          attached.stream()
              .filter(row -> ownerExternalId != null && row.getExternalId().equals(ownerExternalId))
              .findFirst()
              .orElseThrow(
                  () ->
                      inputRejected(
                          provider,
                          "OTHER_TITLE",
                          "the episode belongs to a %s title that is not attached"));
      if (link == null) {
        link =
            linkRepository.save(
                CowatchEpisodeLink.linked(
                    target.getId(),
                    provider,
                    videoId,
                    source.getId(),
                    LinkSource.MANUAL,
                    media,
                    now));
        slot.replace(link);
      } else {
        link.link(videoId, source.getId(), LinkSource.MANUAL);
        link.changeMedia(media);
      }
      attached.forEach(row -> row.removeLeftover(videoId));
    }
    link.touch(now);
    title.touch(now);
    episodeRepository.flush();
    if (provider == Provider.NETFLIX) {
      mirrorNetflix(cowatchTitleId, rows, slots, now);
    }

    return new WriteOutcome(
        current(title, rows),
        CowatchTitleAssembler.label(title),
        true,
        linkDetail(provider, target, from, linkSnapshot(provider, link)));
  }

  /**
   * 영화 직접 넣기 결과(TVING·쿠팡플레이).
   *
   * @param link 링크 쓰기 결과(같은 코드의 직접 링크면 무변경)
   * @param created 이번에 만든 OTT 작품 행. 이미 붙어 있었으면 null
   */
  public record MovieLinkOutcome(WriteOutcome link, CowatchOttTitle created) {}

  /**
   * TVING 영화 직접 넣기(T6, FDH-409 SD-40) — 붙은 TVING 작품 행이 없으면 영화 코드로 행을 만들고({@code MANUAL}, 판은 확장이 정한
   * 값) 같은 트랜잭션에서 직접 링크를 넣는다. 규칙은 {@link #setMovieLink}.
   *
   * @param movieCode 영화 코드 — 작품 행 외부 ID이자 링크 코드
   */
  public MovieLinkOutcome setTvingMovieLink(
      long cowatchTitleId,
      long cowatchEpisodeId,
      String movieCode,
      TvingVersion version,
      Media media,
      Instant now) {
    return setMovieLink(
        cowatchTitleId,
        cowatchEpisodeId,
        Provider.TVING,
        movieCode,
        attachOrder -> CowatchOttTitle.tvingMovie(cowatchTitleId, movieCode, version, attachOrder),
        media,
        now);
  }

  /**
   * 쿠팡플레이 영화 직접 넣기(cowatch-extension#66 계약서 §14) — 영화는 재생 UUID가 작품 UUID와 같다. 붙은 쿠팡플레이 작품 행이 없으면 그
   * UUID로 행을 만들고({@code MANUAL}) 같은 트랜잭션에서 직접 링크를 넣는다. 규칙은 {@link #setMovieLink}.
   *
   * @param movieId 영화 UUID — 작품 행 외부 ID이자 링크 코드
   */
  public MovieLinkOutcome setCoupangPlayMovieLink(
      long cowatchTitleId, long cowatchEpisodeId, String movieId, Media media, Instant now) {
    return setMovieLink(
        cowatchTitleId,
        cowatchEpisodeId,
        Provider.COUPANG_PLAY,
        movieId,
        attachOrder -> CowatchOttTitle.coupangPlayMovie(cowatchTitleId, movieId, attachOrder),
        media,
        now);
  }

  /**
   * 영화 직접 넣기 — 잠근 뒤 붙은 그 OTT 작품 행을 다시 본다. 없으면 {@code newRow}로 행을 만들고 같은 트랜잭션에서 직접 링크를 넣는다. 붙은 행이 같은
   * 코드면 링크만 넣고 행은 바꾸지 않는다. 다른 코드면 422 {@code OTHER_TITLE}이다. 링크 규칙(칸 참·쓰이는 코드 409)은 {@link
   * #setManualLink}와 같다 — 거기서 막히면 만든 행도 함께 되돌아간다.
   *
   * @param newRow 붙인 순서를 받아 만들 OTT 작품 행
   */
  private MovieLinkOutcome setMovieLink(
      long cowatchTitleId,
      long cowatchEpisodeId,
      Provider provider,
      String code,
      IntFunction<CowatchOttTitle> newRow,
      Media media,
      Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    if (title.getKind() != TitleKind.MOVIE) {
      throw new IllegalStateException(
          provider.name() + " movie link on a tv title " + cowatchTitleId);
    }
    List<CowatchOttTitle> attached = attachedOf(cowatchTitleId, provider);
    CowatchOttTitle created = null;
    if (attached.isEmpty()) {
      int attachOrder = ottTitleRepository.findMaxAttachOrder(cowatchTitleId, provider) + 1;
      created = ottTitleRepository.saveAndFlush(newRow.apply(attachOrder));
    } else if (attached.stream().noneMatch(row -> row.getExternalId().equals(code))) {
      throw inputRejected(
          provider, "OTHER_TITLE", "the movie already has another %s title attached");
    }
    WriteOutcome link =
        setManualLink(cowatchTitleId, cowatchEpisodeId, provider, code, code, media, now);
    return new MovieLinkOutcome(link, created);
  }

  /**
   * 링크 지우기 결과(TVING·쿠팡플레이).
   *
   * @param detached 함께 뗀 OTT 작품 행마다의 결과(영화만, 붙인 순). TV 작품은 늘 빈 목록
   */
  public record MovieClearOutcome(WriteOutcome link, List<WriteOutcome> detached) {

    /** 마지막 쓰기 뒤의 작품. */
    public CowatchTitleResult result() {
      return detached.isEmpty() ? link.result() : detached.getLast().result();
    }
  }

  /**
   * TVING 링크 지우기(T7) — 그 칸의 TVING 링크 행을 지운다. 영화면 붙은 TVING 작품 행도 같은 트랜잭션에서 뗀다(FDH-409 SD-40 — 영화의
   * TVING 상태는 「링크 있음/없음」 하나다). TV 작품은 {@link #clearLink}와 같다.
   */
  public MovieClearOutcome clearTvingLink(long cowatchTitleId, long cowatchEpisodeId, Instant now) {
    return clearLinkWithMovie(cowatchTitleId, cowatchEpisodeId, Provider.TVING, now);
  }

  /**
   * 쿠팡플레이 링크 지우기 — 그 칸의 쿠팡플레이 링크 행을 지운다. 영화면 붙은 쿠팡플레이 작품 행도 같은 트랜잭션에서 뗀다(계약서 §14 — TVING 영화와 같다).
   * TV 작품은 {@link #clearLink}와 같다.
   */
  public MovieClearOutcome clearCoupangPlayLink(
      long cowatchTitleId, long cowatchEpisodeId, Instant now) {
    return clearLinkWithMovie(cowatchTitleId, cowatchEpisodeId, Provider.COUPANG_PLAY, now);
  }

  private MovieClearOutcome clearLinkWithMovie(
      long cowatchTitleId, long cowatchEpisodeId, Provider provider, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    WriteOutcome link = clearLink(cowatchTitleId, cowatchEpisodeId, provider, now);
    if (title.getKind() != TitleKind.MOVIE) {
      return new MovieClearOutcome(link, List.of());
    }
    List<WriteOutcome> detached = new ArrayList<>();
    for (CowatchOttTitle row : attachedOf(cowatchTitleId, provider)) {
      detached.add(detach(cowatchTitleId, provider, row.getExternalId(), now));
    }
    return new MovieClearOutcome(link, List.copyOf(detached));
  }

  /** 링크 떼기 — 그 OTT 링크 행을 지운다. 빈 칸이면 무변경이다. */
  public WriteOutcome clearLink(
      long cowatchTitleId, long cowatchEpisodeId, Provider provider, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    CowatchEpisode target = episodeOf(rows, cowatchTitleId, cowatchEpisodeId);
    List<Slot> slots = slots(cowatchTitleId, rows, provider);
    Slot slot = slotOf(slots, target);
    CowatchEpisodeLink link = slot.link();
    if (link == null) {
      return unchanged(title, rows);
    }
    // 떼기의 from은 지금처럼 그 칸 링크 칸 셋 그대로다 — 사라진 칸도 링크 종류를 남긴다.
    Map<String, Object> from = new LinkedHashMap<>();
    from.put(
        provider == Provider.NETFLIX ? "netflixVideoId" : "videoId",
        videoIdValue(provider, link.getVideoId()));
    from.put("linkSource", link.getLinkSource() == null ? null : link.getLinkSource().name());
    from.put("goneVideoId", videoIdValue(provider, link.getGoneVideoId()));
    linkRepository.delete(link);
    slot.clear();
    title.touch(now);
    episodeRepository.flush();
    if (provider == Provider.NETFLIX) {
      mirrorNetflix(cowatchTitleId, rows, slots, now);
    }
    return new WriteOutcome(
        current(title, rows),
        CowatchTitleAssembler.label(title),
        true,
        linkDetail(provider, target, from, linkSnapshot(provider, null)));
  }

  // ─────────────────────────── 넷플릭스 두 곳 쓰기 (LD-2) ───────────────────────────

  /**
   * 새 표의 넷플릭스 링크·작품 행을 옛 칸({@code cowatch_episode.netflix_*})·옛 표({@code cowatch_netflix_title})에
   * 같은 값으로 옮긴다(SPEC-FDH-409-admin §5.5). 같은 트랜잭션이다.
   *
   * <p>바뀌는 칸을 먼저 비우고 flush한 뒤 채운다 — 옛 전역 유일 {@code cowatch_episode_netflix_video_id_key}가 여전히 걸린다.
   *
   * @param slots 새 표 기준 넷플릭스 칸(이번 쓰기 뒤)
   */
  private void mirrorNetflix(
      long cowatchTitleId, List<CowatchEpisode> rows, List<Slot> slots, Instant now) {
    Map<Long, CowatchEpisodeLink> desired = new HashMap<>();
    slots.forEach(
        slot -> {
          if (slot.link() != null) {
            desired.put(slot.episode().getId(), slot.link());
          }
        });
    List<CowatchEpisode> changed = new ArrayList<>();
    for (CowatchEpisode row : rows) {
      if (!legacyState(row).equals(legacyState(desired.get(row.getId())))) {
        changed.add(row);
      }
    }
    if (!changed.isEmpty()) {
      changed.forEach(CowatchEpisode::clearLink);
      episodeRepository.flush();
      for (CowatchEpisode row : changed) {
        CowatchEpisodeLink link = desired.get(row.getId());
        if (link != null) {
          String code = link.getVideoId() != null ? link.getVideoId() : link.getGoneVideoId();
          row.link(Long.parseLong(code), link.getOttTitleRef(), link.getLinkSource());
          if (link.isGone()) {
            row.markGone();
          }
        }
        row.touch(now);
      }
    }
    Map<Long, CowatchOttTitle> ottById = new HashMap<>();
    ottTitleRepository.findAttached(cowatchTitleId).stream()
        .filter(row -> row.getProvider() == Provider.NETFLIX)
        .forEach(row -> ottById.put(row.getId(), row));
    netflixTitleRepository
        .findAttached(cowatchTitleId)
        .forEach(
            legacy -> {
              CowatchOttTitle row = ottById.get(legacy.getId());
              if (row != null) {
                legacy.replaceLeftovers(
                    row.getLeftoverVideoIds().stream().map(Long::parseLong).toList());
              }
            });
    episodeRepository.flush();
  }

  private static String legacyState(CowatchEpisode row) {
    return row.getNetflixVideoId()
        + "/"
        + row.getNetflixTitleRef()
        + "/"
        + row.getLinkSource()
        + "/"
        + row.getGoneVideoId();
  }

  private static String legacyState(CowatchEpisodeLink link) {
    if (link == null) {
      return "null/null/null/null";
    }
    return link.getVideoId()
        + "/"
        + link.getOttTitleRef()
        + "/"
        + link.getLinkSource()
        + "/"
        + link.getGoneVideoId();
  }

  // ─────────────────────────── 러닝타임·연결 ───────────────────────────

  /**
   * 러닝타임 수정 — 값이면 {@code MANUAL}, null이면 §5.2 3항의 TMDB 값으로 되돌린다.
   *
   * @param runtimeSec 1 이상, 또는 null(되돌리기)
   */
  public WriteOutcome updateRuntime(
      long cowatchTitleId, long cowatchEpisodeId, Integer runtimeSec, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    CowatchEpisode target = episodeOf(rows, cowatchTitleId, cowatchEpisodeId);

    if (runtimeSec == null && target.isManuallyAdded()) {
      throw CowatchException.invalidRequest(
          "runtimeSec cannot be null for a manually added episode (it has no TMDB runtime)");
    }
    Integer toSec;
    RuntimeSource toSource;
    if (runtimeSec != null) {
      toSec = runtimeSec;
      toSource = RuntimeSource.MANUAL;
    } else {
      toSec = TmdbMerge.storedRuntimeSec(target.getTmdbRuntimeMin());
      toSource = toSec == null ? null : RuntimeSource.TMDB;
    }
    if (Objects.equals(target.getRuntimeSec(), toSec) && target.getRuntimeSource() == toSource) {
      return unchanged(title, rows);
    }
    Map<String, Object> from = runtimeSnapshot(target.getRuntimeSec(), target.getRuntimeSource());
    target.changeRuntime(toSec, toSource);
    target.touch(now);
    title.touch(now);
    episodeRepository.flush();

    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("cowatchEpisodeId", target.getId());
    detail.put("cumulativeNumber", target.getCumulativeNumber());
    detail.put("from", from);
    detail.put("to", runtimeSnapshot(toSec, toSource));
    return new WriteOutcome(current(title, rows), CowatchTitleAssembler.label(title), true, detail);
  }

  /**
   * 우리 회차 연결 저장 — 보낸 짝이 이 작품 연결 전부다(전체 교체). §3.2 검증 3~5를 잠근 뒤 본다. 어기면 아무것도 바꾸지 않는다.
   *
   * @param animeEpisodeIds 그 우리 작품의 회차 전부(core에서 읽은 것). {@code animeId}가 null이면 비어 있다
   */
  public WriteOutcome saveEpisodeLinks(
      long cowatchTitleId, Long animeId, List<Link> links, Set<Long> animeEpisodeIds, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    Map<Long, CowatchEpisode> byId = new HashMap<>();
    rows.forEach(row -> byId.put(row.getId(), row));

    for (Link link : links) {
      if (!byId.containsKey(link.cowatchEpisodeId())
          || !animeEpisodeIds.contains(link.episodeId())) {
        throw CowatchException.invalidRequest(
            "links[] must pair this title's episodes with the anime's episodes");
      }
    }
    Set<Long> seenCowatch = new HashSet<>();
    Set<Long> seenOurs = new HashSet<>();
    for (Link link : links) {
      if (!seenCowatch.add(link.cowatchEpisodeId()) || !seenOurs.add(link.episodeId())) {
        throw CowatchException.episodeLinkConflict("links[] repeats an episode");
      }
    }
    if (!seenOurs.isEmpty()
        && !episodeRepository.findEpisodeUsesByOtherTitles(cowatchTitleId, seenOurs).isEmpty()) {
      throw CowatchException.episodeLinkConflict(
          "another cowatch title already links one of these episodes");
    }

    Map<Long, Long> desired = new HashMap<>();
    links.forEach(link -> desired.put(link.cowatchEpisodeId(), link.episodeId()));
    int changedCount = 0;
    for (CowatchEpisode row : rows) {
      if (!Objects.equals(row.getEpisodeId(), desired.get(row.getId()))) {
        changedCount++;
      }
    }
    Long fromAnimeId = title.getAnimeId();
    if (changedCount == 0 && Objects.equals(fromAnimeId, animeId)) {
      return unchanged(title, rows);
    }

    episodeRepository.clearEpisodeLinks(cowatchTitleId, now);
    // 벌크 UPDATE가 영속 컨텍스트를 비웠다 — 잠금은 DB에 남아 있고 엔티티만 다시 읽는다.
    CowatchTitle fresh = titleRepository.findLive(cowatchTitleId).orElseThrow();
    List<CowatchEpisode> freshRows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    for (CowatchEpisode row : freshRows) {
      Long episodeId = desired.get(row.getId());
      if (episodeId != null) {
        row.linkEpisode(episodeId);
        row.touch(now);
      }
    }
    fresh.linkAnime(animeId);
    fresh.touch(now);
    episodeRepository.flush();

    Map<String, Object> detail = new LinkedHashMap<>();
    Map<String, Object> animeChange = new LinkedHashMap<>();
    animeChange.put("from", fromAnimeId);
    animeChange.put("to", animeId);
    detail.put("animeId", animeChange);
    detail.put("linkedCount", desired.size());
    detail.put("changedCount", changedCount);
    return new WriteOutcome(
        current(fresh, freshRows), CowatchTitleAssembler.label(fresh), true, detail);
  }

  // ─────────────────────────── 시즌·화 번호 ───────────────────────────

  /**
   * 번호 고치기·되돌리기(#30, §5.6 4·5항) — 번호만 UPDATE하고 회차 ID는 그대로다(SD-36).
   *
   * @param number 고칠 번호. null이면 자동 번호로 되돌린다(TMDB 회차만)
   * @throws CowatchException 영화 409·회차 404·직접 추가한 회차의 되돌리기 400·겹침 409
   */
  public WriteOutcome changeEpisodeNumber(
      long cowatchTitleId, long cowatchEpisodeId, EpisodeNumber number, Instant now) {
    episodeRepository.deferNumberChecks();
    CowatchTitle title = lock(cowatchTitleId);
    requireTv(title);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    CowatchEpisode target = episodeOf(rows, cowatchTitleId, cowatchEpisodeId);
    if (number == null && target.isManuallyAdded()) {
      throw CowatchException.invalidRequest(
          "a manually added episode has no automatic number to revert to");
    }
    EpisodeNumber to = number == null ? EpisodeNumbering.autoOf(target) : number;
    NumberSource toSource = number == null ? NumberSource.TMDB : NumberSource.MANUAL;
    if (EpisodeNumbering.sameNumber(target, to) && target.getNumberSource() == toSource) {
      return unchanged(title, rows);
    }
    requireNoConflict(rows, target, to);

    Map<String, Object> from = numberSnapshot(target);
    if (number == null) {
      target.revertNumber();
    } else {
      target.changeNumber(to.season(), to.episode());
    }
    target.touch(now);
    EpisodeNumbering.renumberCumulative(rows, now);
    title.touch(now);
    episodeRepository.flush();

    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("cowatchEpisodeId", target.getId());
    detail.put("cumulativeNumber", target.getCumulativeNumber());
    detail.put("from", from);
    detail.put("to", numberSnapshot(target));
    return new WriteOutcome(current(title, rows), CowatchTitleAssembler.label(title), true, detail);
  }

  /** 회차 직접 추가 결과 — 새 회차 ID를 더한다. */
  public record AddOutcome(WriteOutcome outcome, long cowatchEpisodeId) {}

  /**
   * 회차 직접 추가(#31, §5.6 6항) — 아무 회차도 쓰지 않는 번호에만 넣고 다른 회차 번호는 밀지 않는다(SD-37).
   *
   * @throws CowatchException 영화 409·겹침 409
   */
  public AddOutcome addEpisode(
      long cowatchTitleId,
      EpisodeNumber number,
      int runtimeSec,
      String titleKo,
      String titleEn,
      LocalDate airDate,
      Instant now) {
    episodeRepository.deferNumberChecks();
    CowatchTitle title = lock(cowatchTitleId);
    requireTv(title);
    List<CowatchEpisode> rows =
        new ArrayList<>(episodeRepository.findLiveByTitleId(cowatchTitleId));
    requireNoConflict(rows, null, number);

    CowatchEpisode added =
        episodeRepository.save(
            CowatchEpisode.manuallyAdded(
                cowatchTitleId,
                number.season(),
                number.episode(),
                0,
                runtimeSec,
                titleKo,
                titleEn,
                airDate,
                now));
    rows.add(added);
    EpisodeNumbering.renumberCumulative(rows, now);
    title.touch(now);
    episodeRepository.flush();

    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("cowatchEpisodeId", added.getId());
    detail.put("cumulativeNumber", added.getCumulativeNumber());
    detail.put("seasonNumber", added.getSeasonNumber());
    detail.put("episodeNumber", added.getEpisodeNumber());
    detail.put("runtimeSec", added.getRuntimeSec());
    return new AddOutcome(
        new WriteOutcome(current(title, rows), CowatchTitleAssembler.label(title), true, detail),
        added.getId());
  }

  /**
   * 직접 추가한 회차 지우기(#32, §5.6 7항) — soft delete하며 화·통산 번호를 {@code -id}로 비켜 둔다(LD-17). 남은 회차의 통산을 다시
   * 매긴다.
   *
   * @throws CowatchException 영화 409·회차 404·TMDB 회차 409
   */
  public WriteOutcome deleteEpisode(long cowatchTitleId, long cowatchEpisodeId, Instant now) {
    episodeRepository.deferNumberChecks();
    CowatchTitle title = lock(cowatchTitleId);
    requireTv(title);
    List<CowatchEpisode> rows =
        new ArrayList<>(episodeRepository.findLiveByTitleId(cowatchTitleId));
    CowatchEpisode target = episodeOf(rows, cowatchTitleId, cowatchEpisodeId);
    if (!target.isManuallyAdded()) {
      throw CowatchException.episodeNotDeletable(cowatchEpisodeId);
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("cowatchEpisodeId", target.getId());
    detail.put("cumulativeNumber", target.getCumulativeNumber());
    detail.put("seasonNumber", target.getSeasonNumber());
    detail.put("episodeNumber", target.getEpisodeNumber());

    // 그 회차의 링크 행을 두 OTT 모두 지운다(ARCH §4). 옛 칸은 건드리지 않는다 — 지운 회차는 옛 유일 제약 밖이다(§5.5).
    linkRepository.deleteAll(
        linkRepository.findLiveByTitleId(cowatchTitleId).stream()
            .filter(link -> link.getCowatchEpisodeId() == target.getId().longValue())
            .toList());
    episodeRepository.flush();
    target.deleteManuallyAdded(now);
    rows.remove(target);
    EpisodeNumbering.renumberCumulative(rows, now);
    title.touch(now);
    episodeRepository.flush();
    return new WriteOutcome(current(title, rows), CowatchTitleAssembler.label(title), true, detail);
  }

  // ─────────────────────────── 포스터·공개·삭제 ───────────────────────────

  /** 포스터 칸 하나의 키를 쓴다. 키가 내용 해시라 같은 바이트면 같은 키이고 무변경이다. 다른 칸은 건드리지 않는다. */
  public WriteOutcome changePoster(
      long cowatchTitleId, CowatchPoster poster, String assetKey, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    String from = poster.keyOf(title);
    if (Objects.equals(from, assetKey)) {
      return unchanged(title);
    }
    poster.change(title, assetKey);
    title.touch(now);
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from);
    change.put("to", assetKey);
    return written(title, Map.of(poster.detailField(), change));
  }

  /** 포스터 칸 하나 지우기 — 그 칸의 키만 비우고 저장소 객체는 지우지 않는다. */
  public WriteOutcome deletePoster(long cowatchTitleId, CowatchPoster poster, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    String from = poster.keyOf(title);
    if (from == null) {
      return unchanged(title);
    }
    poster.change(title, null);
    title.touch(now);
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from);
    return written(title, Map.of(poster.detailField(), change));
  }

  /** 공개 결과 — 켤 때만 링크가 없는 회차를 싣는다(SD-10). */
  public record PublicationOutcome(
      WriteOutcome outcome, List<PublicationResult.Unselectable> unselectableEpisodes) {}

  /** 공개 켜기·끄기 — 조건 없이 오간다(SD-10). */
  public PublicationOutcome changePublication(long cowatchTitleId, boolean published, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    List<PublicationResult.Unselectable> unselectable =
        published ? unselectable(cowatchTitleId, rows) : List.of();
    if (title.isPublished() == published) {
      return new PublicationOutcome(unchanged(title, rows), unselectable);
    }
    title.publish(published);
    title.touch(now);
    Map<String, Object> detail =
        published ? Map.of("unselectableCount", unselectable.size()) : Map.of();
    return new PublicationOutcome(
        new WriteOutcome(current(title, rows), CowatchTitleAssembler.label(title), true, detail),
        unselectable);
  }

  /** 정기 갱신 켜기·끄기 — {@code auto_refresh}와 {@code updated_at}만 바꾼다. 같은 값이면 무변경(SD-40). */
  public WriteOutcome changeAutoRefresh(long cowatchTitleId, boolean autoRefresh, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    if (title.isAutoRefresh() == autoRefresh) {
      return unchanged(title);
    }
    title.changeAutoRefresh(autoRefresh);
    title.touch(now);
    return written(title, Map.of());
  }

  /**
   * 삭제 — 비공개만(SD-11). 작품·붙은 OTT 작품·회차의 {@code deleted_at}을 한 트랜잭션에 채우고, 그 회차들의 링크 행을 두 OTT 모두
   * 지운다(ARCH §4). 옛 넷플릭스 칸·연결·커버 값은 남긴다(§5.5).
   *
   * @return 이력 재료(결과 없음 — 빈 바디 200). {@code linkCount}는 넷플릭스 링크 수(뜻 그대로), {@code tvingLinkCount}는
   *     TVING 링크 수, {@code coupangPlayLinkCount}는 쿠팡플레이 링크 수
   */
  public WriteOutcome delete(long cowatchTitleId, Instant now) {
    CowatchTitle title = lock(cowatchTitleId);
    if (title.isPublished()) {
      throw CowatchException.titlePublished(cowatchTitleId);
    }
    List<CowatchEpisode> rows = episodeRepository.findLiveByTitleId(cowatchTitleId);
    List<CowatchEpisodeLink> links = linkRepository.findLiveByTitleId(cowatchTitleId);
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("episodeCount", rows.size());
    detail.put("linkCount", linkCount(links, Provider.NETFLIX));
    detail.put("linkedCount", rows.stream().filter(row -> row.getEpisodeId() != null).count());
    detail.put("tvingLinkCount", linkCount(links, Provider.TVING));
    detail.put("coupangPlayLinkCount", linkCount(links, Provider.COUPANG_PLAY));
    linkRepository.deleteAll(links);
    episodeRepository.flush();
    ottTitleRepository.findAttached(cowatchTitleId).forEach(row -> row.delete(now));
    netflixTitleRepository.findAttached(cowatchTitleId).forEach(row -> row.delete(now));
    rows.forEach(row -> row.delete(now));
    title.delete(now);
    episodeRepository.flush();
    return new WriteOutcome(null, CowatchTitleAssembler.label(title), true, detail);
  }

  private static long linkCount(List<CowatchEpisodeLink> links, Provider provider) {
    return links.stream().filter(link -> link.getProvider() == provider && link.isLinked()).count();
  }

  // ─────────────────────────── 내부 ───────────────────────────

  private CowatchTitle lock(long cowatchTitleId) {
    return titleRepository
        .findByIdForUpdate(cowatchTitleId)
        .orElseThrow(() -> CowatchException.titleNotFound(cowatchTitleId));
  }

  /** 그룹·번호 고치기·회차 추가·지우기는 TV 작품만 된다(SD-32). */
  private static void requireTv(CowatchTitle title) {
    if (title.getKind() == TitleKind.MOVIE) {
      throw CowatchException.titleIsMovie(title.getId());
    }
  }

  /**
   * 한 회차의 번호를 바꾸거나 새 회차를 넣을 때의 겹침(§5.6 5항).
   *
   * @param target 번호를 바꿀 회차. 새 회차면 null
   */
  private static void requireNoConflict(
      List<CowatchEpisode> rows, CowatchEpisode target, EpisodeNumber number) {
    List<EpisodeNumbering.Candidate> candidates = new ArrayList<>();
    for (CowatchEpisode row : rows) {
      EpisodeNumber to = row == target ? number : EpisodeNumbering.displayOf(row);
      candidates.add(EpisodeNumbering.Candidate.of(row, to));
    }
    if (target == null) {
      candidates.add(new EpisodeNumbering.Candidate(null, null, null, number));
    }
    List<EpisodeNumbering.Conflict> conflicts = EpisodeNumbering.conflicts(candidates);
    if (!conflicts.isEmpty()) {
      throw numberConflict(conflicts);
    }
  }

  private static CowatchException numberConflict(List<EpisodeNumbering.Conflict> conflicts) {
    return CowatchException.episodeNumberConflict(EpisodeNumbering.toProblemProperty(conflicts));
  }

  private static Map<String, Object> numberSnapshot(CowatchEpisode row) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("seasonNumber", row.getSeasonNumber());
    snapshot.put("episodeNumber", row.getEpisodeNumber());
    snapshot.put("numberSource", row.getNumberSource().name());
    return snapshot;
  }

  private static Map<String, Object> groupSnapshot(String groupId, String groupName) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("groupId", groupId);
    snapshot.put("groupName", groupName);
    return snapshot;
  }

  private static CowatchEpisode episodeOf(
      List<CowatchEpisode> rows, long cowatchTitleId, long cowatchEpisodeId) {
    return rows.stream()
        .filter(row -> row.getId() == cowatchEpisodeId)
        .findFirst()
        .orElseThrow(() -> CowatchException.episodeNotFound(cowatchTitleId, cowatchEpisodeId));
  }

  /** 그 코드를 이 작품 다른 칸이나 지우지 않은 다른 같이보기 작품이 쓰면 409(§2). */
  private void requireUnused(
      long cowatchTitleId, Provider provider, List<Slot> slots, String videoId) {
    boolean usedHere = slots.stream().anyMatch(slot -> videoId.equals(slot.videoId()));
    if (usedHere || !usedByOtherTitles(cowatchTitleId, provider, List.of(videoId)).isEmpty()) {
      throw episodeInUse(provider, "the %s episode is already linked");
    }
  }

  private Set<String> usedByOtherTitles(
      long cowatchTitleId, Provider provider, Collection<String> videoIds) {
    if (videoIds.isEmpty()) {
      return Set.of();
    }
    return new HashSet<>(
        linkRepository.findVideoIdsUsedByOtherTitles(
            cowatchTitleId, provider, Set.copyOf(videoIds)));
  }

  /** 붙은 그 OTT 작품, 붙인 순. */
  private List<CowatchOttTitle> attachedOf(long cowatchTitleId, Provider provider) {
    return ottTitleRepository.findAttached(cowatchTitleId).stream()
        .filter(row -> row.getProvider() == provider)
        .toList();
  }

  /** 통산 순 칸 — 잠근 뒤 읽은 그 OTT 링크 행과 짝짓는다. */
  private List<Slot> slots(long cowatchTitleId, List<CowatchEpisode> rows, Provider provider) {
    return OttMerge.slots(rows, provider, linkRepository.findLiveByTitleId(cowatchTitleId));
  }

  private static Slot slotOf(List<Slot> slots, CowatchEpisode target) {
    return slots.stream().filter(slot -> slot.episode() == target).findFirst().orElseThrow();
  }

  /** 커서 시작 위치 — 넷플릭스는 늘 통산 1, TVING·쿠팡플레이는 §5.2 표. */
  private static int startOf(
      Provider provider, OttMerge.StartCursor cursor, List<Slot> slots, CowatchOttTitle row) {
    if (provider == Provider.NETFLIX) {
      return 0;
    }
    return cursor.startOf(OttMerge.indexOf(slots, row.getStartCowatchEpisodeId()));
  }

  /** 붙은 TVING 작품의 판 — 없으면 null(제한 없음, §5.3). */
  static TvingVersion attachedVersion(List<CowatchOttTitle> attachedTving) {
    return attachedTving.isEmpty() ? null : attachedTving.getFirst().getVersion();
  }

  private static CowatchException episodeInUse(Provider provider, String detail) {
    String formatted = detail.formatted(provider.name().toLowerCase(Locale.ROOT));
    return switch (provider) {
      case NETFLIX -> CowatchException.netflixEpisodeInUse(formatted);
      case TVING -> CowatchException.tvingEpisodeInUse(formatted);
      case COUPANG_PLAY -> CowatchException.coupangPlayEpisodeInUse(formatted);
    };
  }

  private static CowatchException titleNotAttached(Provider provider, String externalId) {
    return switch (provider) {
      case NETFLIX -> CowatchException.netflixTitleNotAttached(Long.parseLong(externalId));
      case TVING -> CowatchException.tvingTitleNotAttached(externalId);
      case COUPANG_PLAY -> CowatchException.coupangPlayTitleNotAttached(externalId);
    };
  }

  /**
   * 직접 넣기 거부 — 서버가 내는 사유 둘({@code NO_ATTACHED_TITLE}·{@code OTHER_TITLE}).
   *
   * @param detail OTT 이름 자리 {@code %s}가 하나 있는 영문
   */
  private static CowatchException inputRejected(Provider provider, String reason, String detail) {
    String formatted = detail.formatted(provider.name().toLowerCase(Locale.ROOT));
    return switch (provider) {
      case NETFLIX ->
          CowatchException.netflixInputRejected(
              NetflixRejectReason.valueOf(reason), null, formatted);
      case TVING ->
          CowatchException.tvingInputRejected(TvingRejectReason.valueOf(reason), null, formatted);
      case COUPANG_PLAY ->
          CowatchException.coupangPlayInputRejected(
              CoupangPlayRejectReason.valueOf(reason), null, formatted);
    };
  }

  /**
   * 공개 때 고를 수 없는 회차(④, SPEC-FDH-409-admin §3.3) — 붙은 OTT 어느 쪽에도 살아 있는 링크가 없는 회차. 사유는 붙은 OTT 링크 중
   * 사라짐이 있으면 {@code GONE}, 아니면 {@code NO_LINK}.
   */
  private List<PublicationResult.Unselectable> unselectable(
      long cowatchTitleId, List<CowatchEpisode> rows) {
    Set<Provider> attachedProviders = EnumSet.noneOf(Provider.class);
    ottTitleRepository
        .findAttached(cowatchTitleId)
        .forEach(row -> attachedProviders.add(row.getProvider()));
    Map<Long, List<CowatchEpisodeLink>> linksByEpisode = new HashMap<>();
    linkRepository.findLiveByTitleId(cowatchTitleId).stream()
        .filter(link -> attachedProviders.contains(link.getProvider()))
        .forEach(
            link ->
                linksByEpisode
                    .computeIfAbsent(link.getCowatchEpisodeId(), key -> new ArrayList<>())
                    .add(link));
    return rows.stream()
        .filter(
            row ->
                linksByEpisode.getOrDefault(row.getId(), List.of()).stream()
                    .noneMatch(CowatchEpisodeLink::isLinked))
        .sorted(Comparator.comparingInt(CowatchEpisode::getCumulativeNumber))
        .map(
            row ->
                new PublicationResult.Unselectable(
                    row.getId(),
                    row.getCumulativeNumber(),
                    row.getSeasonNumber(),
                    row.getEpisodeNumber(),
                    linksByEpisode.getOrDefault(row.getId(), List.of()).stream()
                            .anyMatch(CowatchEpisodeLink::isGone)
                        ? "GONE"
                        : "NO_LINK"))
        .toList();
  }

  /** 쓰기 뒤 작품 조회 한 벌 — flush하고 OTT 작품·링크·상태 행을 다시 읽어 만든다. */
  private CowatchTitleResult current(CowatchTitle title, List<CowatchEpisode> rows) {
    episodeRepository.flush();
    return assembler.assemble(
        title,
        ottTitleRepository.findAttached(title.getId()),
        rows,
        linkRepository.findLiveByTitleId(title.getId()),
        statusRepository.findByTitleId(title.getId()));
  }

  private WriteOutcome unchanged(CowatchTitle title, List<CowatchEpisode> rows) {
    return new WriteOutcome(
        current(title, rows), CowatchTitleAssembler.label(title), false, Map.of());
  }

  private WriteOutcome unchanged(CowatchTitle title) {
    return unchanged(title, episodeRepository.findLiveByTitleId(title.getId()));
  }

  private WriteOutcome written(CowatchTitle title, Map<String, Object> detail) {
    return new WriteOutcome(
        current(title, episodeRepository.findLiveByTitleId(title.getId())),
        CowatchTitleAssembler.label(title),
        true,
        detail);
  }

  /**
   * 이력 {@code from}·{@code to} — 넷플릭스는 지금처럼 {@code {netflixVideoId, linkSource}}, TVING은 {@code
   * {videoId, linkSource}}.
   */
  private static Map<String, Object> linkSnapshot(Provider provider, CowatchEpisodeLink link) {
    String videoId = link == null ? null : link.getVideoId();
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put(
        provider == Provider.NETFLIX ? "netflixVideoId" : "videoId",
        videoIdValue(provider, videoId));
    snapshot.put(
        "linkSource",
        videoId == null || link.getLinkSource() == null ? null : link.getLinkSource().name());
    return snapshot;
  }

  /** 이력에 남기는 코드 값 — 넷플릭스는 지금처럼 숫자, TVING·쿠팡플레이는 문자열. */
  private static Object videoIdValue(Provider provider, String videoId) {
    if (videoId == null) {
      return null;
    }
    return provider == Provider.NETFLIX ? Long.valueOf(videoId) : videoId;
  }

  private static Map<String, Object> linkDetail(
      Provider provider, CowatchEpisode row, Map<String, Object> from, Map<String, Object> to) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("cowatchEpisodeId", row.getId());
    detail.put("cumulativeNumber", row.getCumulativeNumber());
    detail.put("provider", provider.name());
    detail.put("from", from);
    detail.put("to", to);
    return detail;
  }

  private static Map<String, Object> runtimeSnapshot(Integer runtimeSec, RuntimeSource source) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("runtimeSec", runtimeSec);
    snapshot.put("runtimeSource", source == null ? null : source.name());
    return snapshot;
  }

  private static String linkState(CowatchEpisodeLink link) {
    return link.getVideoId()
        + "/"
        + link.getOttTitleRef()
        + "/"
        + link.getLinkSource()
        + "/"
        + link.getGoneVideoId()
        + "/"
        + link.media();
  }

  private static void putChange(Map<String, Object> detail, String field, Object from, Object to) {
    if (Objects.equals(from, to)) {
      return;
    }
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from);
    change.put("to", to);
    detail.put(field, change);
  }
}
