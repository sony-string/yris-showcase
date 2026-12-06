package com.yris.admin.cowatch.service;

import com.yris.admin.common.config.TvingProviderProperties;
import com.yris.admin.cowatch.dto.interdomain.command.AttachTvingTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearTvingLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachTvingTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTvingCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportTvingRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetTvingLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.query.TvingPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingConfigResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingPreviewResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.exception.TvingRejectReason;
import com.yris.admin.cowatch.service.CowatchTitleReader.Snapshot;
import com.yris.admin.cowatch.service.CowatchTitleWriter.TvingAttach;
import com.yris.admin.cowatch.service.CowatchTitleWriter.TvingAttachOutcome;
import com.yris.admin.cowatch.service.CowatchTitleWriter.TvingAttached;
import com.yris.admin.cowatch.service.OttMerge.Collected;
import com.yris.admin.cowatch.service.OttMerge.FillPlan;
import com.yris.admin.cowatch.service.OttMerge.Slot;
import com.yris.admin.cowatch.service.TvingUploadValidator.LinkUpload;
import com.yris.admin.cowatch.service.TvingUploadValidator.RefreshFailure;
import com.yris.admin.cowatch.service.TvingUploadValidator.TitleUpload;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.entity.TvingVersion;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * TVING 수집 흐름 — 설정·미리보기·붙이기·다시 수집·실패 보고·직접 넣기·떼기(SPEC-FDH-409-admin §3.1 T1~T8).
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> 검사 → 스냅샷 → {@link CowatchTitleWriter}(작품 행을 잠근 한 트랜잭션) → 커밋 뒤
 * 이력(§5.7, 넷플릭스 흐름과 같은 구조).
 *
 * <p><strong>TVING은 부르지 않는다</strong>(SD-10). 관리자 크롬의 어드민 확장이 모은 결과를 화면이 올리면 형식을 검사해({@link
 * TvingUploadValidator}) 합친다. TVING 제목은 미리보기·대조 응답에만 담고 DB·목록·이력에 남기지 않는다(NFR-3).
 */
@Service
public class CowatchTvingService {

  /** 이력 {@code collector} — TVING 결과를 모은 것이 어드민 확장이다(§3.5). */
  private static final String COLLECTOR_EXTENSION = "EXTENSION";

  /** 유일 위반 메시지의 TVING 작품 코드. */
  private static final Pattern TITLE_ID_IN_MESSAGE = Pattern.compile("P\\d{9}");

  private final CowatchTitleReader reader;
  private final CowatchTitleWriter writer;
  private final CowatchAnimeReader animeReader;
  private final CowatchAuditTrail auditTrail;
  private final TvingProviderProperties tvingProperties;
  private final Clock clock;

  public CowatchTvingService(
      CowatchTitleReader reader,
      CowatchTitleWriter writer,
      CowatchAnimeReader animeReader,
      CowatchAuditTrail auditTrail,
      TvingProviderProperties tvingProperties,
      Clock clock) {
    this.reader = reader;
    this.writer = writer;
    this.animeReader = animeReader;
    this.auditTrail = auditTrail;
    this.tvingProperties = tvingProperties;
    this.clock = clock;
  }

  /** T1 — TVING 웹 공개 값. 값이 바뀌면 yaml만 바꿔 재기동한다(LD-15). */
  public TvingConfigResult config() {
    return new TvingConfigResult(tvingProperties.apiKey(), tvingProperties.fixedParams());
  }

  /**
   * T2 미리보기 — 고른 순서대로 §5.2로 끼웠을 때의 짝만 계산하고 쓰지 않는다. 화면은 이 {@code collected}를 들고 있다가 붙이기에 그대로 올린다.
   */
  public TvingPreviewResult preview(TvingPreviewQuery query) {
    Prepared prepared = prepare(query.cowatchTitleId(), query.titles(), query.extensionVersion());
    Snapshot snapshot = prepared.snapshot();
    List<Slot> slots = snapshot.slots(Provider.TVING);
    int emptyEpisodeCount = OttMerge.fillableCount(slots);
    OttMerge.StartCursor cursor = replayedCursor(slots, snapshot.attached(Provider.TVING));
    Set<String> used =
        reader.videoIdsUsedByOtherTitles(
            query.cowatchTitleId(), Provider.TVING, prepared.allVideoIds());
    Instant now = clock.instant();

    List<TvingPreviewResult.Title> titles = new ArrayList<>();
    for (int index = 0; index < prepared.uploads().size(); index++) {
      TitleUpload upload = prepared.uploads().get(index);
      CollectedTving collected = upload.collected();
      int start = cursor.startOf(OttMerge.indexOf(slots, upload.startCowatchEpisodeId()));
      FillPlan plan = OttMerge.planFill(slots, collected.videoIds(), used, start);
      OttMerge.simulate(slots, Provider.TVING, plan, now);
      cursor.advance(start, plan.lastAssigned());
      titles.add(
          new TvingPreviewResult.Title(
              collected.tvingTitleId(),
              Objects.requireNonNullElse(
                  collected.title(), CowatchTitleAssembler.tvingLabel(collected.tvingTitleId())),
              prepared.mismatches().get(index),
              start < slots.size() ? slots.get(start).episode().getId() : null,
              plan.assignments().entrySet().stream()
                  .map(
                      pair ->
                          new TvingPreviewResult.Pair(
                              slots.get(pair.getKey()).episode().getId(), pair.getValue()))
                  .toList(),
              plan.leftovers().size(),
              plan.inUseSkipped()));
    }
    return new TvingPreviewResult(titles, emptyEpisodeCount);
  }

  /**
   * T3 붙이기 — 미리보기에 쓴 모은 결과 그대로 한 트랜잭션에서 모두 붙인다. 한 작품이라도 검사에 걸리면 전부 거절하고 아무것도 쓰지 않는다. 잠근 뒤 이미 붙음·판을
   * 다시 보고, 잠근 뒤 경합은 인덱스 이름으로 409다.
   */
  public TvingCollectResult attach(AttachTvingTitlesCommand command) {
    Prepared prepared =
        prepare(command.cowatchTitleId(), command.titles(), command.extensionVersion());
    List<TvingAttach> requests = new ArrayList<>();
    for (int index = 0; index < prepared.uploads().size(); index++) {
      TitleUpload upload = prepared.uploads().get(index);
      requests.add(
          new TvingAttach(
              upload.collected().tvingTitleId(),
              upload.collected().bundleCode(),
              upload.version(),
              upload.startCowatchEpisodeId(),
              prepared.mismatches().get(index),
              upload.collected().merged()));
    }
    long titleId = command.cowatchTitleId();
    TvingAttachOutcome outcome;
    try {
      outcome = writer.attachTving(titleId, requests, clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.TVING, conflictedTitleId(exception, requests));
    }
    for (TvingAttached attached : outcome.titles()) {
      TvingAttach request = attached.request();
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("tvingTitleId", request.tvingTitleId());
      detail.put("version", request.version().name());
      detail.put("bundleCode", request.bundleCode());
      detail.put("startCowatchEpisodeId", request.startCowatchEpisodeId());
      detail.put("titleMismatch", request.titleMismatch());
      detail.put("linked", attached.linked());
      detail.put("gone", List.of());
      detail.put("returned", List.of());
      detail.put("leftover", attached.leftover());
      detail.put("inUseSkipped", attached.inUseSkipped());
      auditTrail.succeeded(
          command.actorName(),
          CowatchAuditActions.TVING_ATTACH,
          titleId,
          outcome.label(),
          withCollector(detail, prepared.extensionVersion()));
    }
    return new TvingCollectResult(
        withRegistration(outcome.result()),
        outcome.summary(),
        episodeTitles(prepared.uploads().stream().map(TitleUpload::collected).toList()));
  }

  /**
   * T4 다시 수집 — 붙인 순서대로 작품마다 사라짐 → 돌아옴 → 채우기를 하고 TVING 상태 행만 성공으로 바꾼다(§2). 지금 붙은 작품이 하나라도 {@code
   * collected}에 없으면 400, 붙지 않은 작품은 무시한다. 붙은 작품이 없으면 200과 빈 {@code summary}이며 쓰기·이력이 없다.
   *
   * <p>영화는 다시 수집하지 않는다 — 직접 넣은 영화 링크가 있어도 422 {@code MOVIE}다(FDH-409 SD-40). 검사 순서: 본문 400 → 작품 404
   * → 영화 422.
   */
  public TvingCollectResult refresh(RefreshTvingCommand command) {
    List<CollectedTving> uploaded = TvingUploadValidator.refreshCollected(command.collected());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    requireTv(snapshot);
    List<CowatchOttTitle> attached = snapshot.attached(Provider.TVING);
    if (attached.isEmpty()) {
      return new TvingCollectResult(
          withRegistration(reader.detail(titleId)),
          NetflixCollectResult.Summary.empty(),
          List.of());
    }
    Map<String, CollectedTving> byTitleId = new HashMap<>();
    uploaded.forEach(collected -> byTitleId.put(collected.tvingTitleId(), collected));
    Map<Long, Collected> collectedByRef = new LinkedHashMap<>();
    for (CowatchOttTitle row : attached) {
      CollectedTving collected = byTitleId.get(row.getExternalId());
      if (collected == null) {
        throw CowatchException.invalidRequest("collected must include every attached tving title");
      }
      collectedByRef.put(row.getId(), collected.merged());
    }

    CowatchTitleWriter.OttOutcome outcome;
    try {
      outcome =
          writer.refresh(
              titleId, Provider.TVING, collectedByRef, clock.instant(), command.actorName());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.TVING, null);
    }
    if (!outcome.changed()) {
      return new TvingCollectResult(
          withRegistration(outcome.result()), outcome.summary(), List.of());
    }
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.TVING_REFRESH,
        titleId,
        outcome.label(),
        withCollector(summaryDetail(outcome.summary()), extensionVersion));
    return new TvingCollectResult(
        withRegistration(outcome.result()), outcome.summary(), episodeTitles(uploaded));
  }

  /**
   * T5 다시 수집 실패 보고 — TVING 상태 행에만 사유·시각을 남긴다. 회차·링크·다른 OTT 상태 행은 그대로다(SC-5).
   *
   * <p>검사 순서: 본문 400 → 작품 404 → 영화 422 {@code MOVIE}(FDH-409 SD-40) → TVING 작품 없음 400 → 보고 작품이 안 붙음
   * 400.
   */
  public CowatchTitleResult reportRefreshFailure(ReportTvingRefreshFailureCommand command) {
    RefreshFailure failure =
        TvingUploadValidator.refreshFailure(
            command.code(), command.reason(), command.tvingTitleId());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    requireTv(snapshot);
    if (snapshot.attached(Provider.TVING).isEmpty()) {
      throw CowatchException.invalidRequest("no tving title is attached");
    }
    if (failure.tvingTitleId() != null
        && snapshot.attachedByExternalId(Provider.TVING, failure.tvingTitleId()).isEmpty()) {
      throw CowatchException.invalidRequest("tvingTitleId is not attached");
    }

    Map<String, Object> extra = new LinkedHashMap<>();
    if (failure.tvingTitleId() != null) {
      extra.put("tvingTitleId", failure.tvingTitleId());
    }
    if (failure.reason() != null) {
      extra.put("reason", failure.reason().name());
    }
    String label =
        writer.recordOttFailure(
            titleId,
            Provider.TVING,
            failure.code(),
            failure.message(),
            clock.instant(),
            command.actorName());
    auditTrail.failed(
        command.actorName(),
        CowatchAuditActions.TVING_REFRESH,
        titleId,
        label,
        Provider.TVING.name(),
        failure.code(),
        withCollector(extra, extensionVersion));
    return withRegistration(reader.detail(titleId));
  }

  /**
   * T6 링크 직접 넣기 — 소속 작품·길이·구간은 확장이 확인해 올린 값이다. 그 칸의 지금 자동 코드나 사라진 코드와 같으면 소속 작품 없이 출처 그대로 직접 링크로
   * 쓴다. 이미 같은 코드의 직접 링크면 무변경이다.
   *
   * <p>검사 순서(넷플릭스 #14와 같음): 본문 400 → 작품 404 → 작품 종류별 본문 400 → 회차 404 → TVING 작품 없음 422 {@code
   * NO_ATTACHED_TITLE} → (자동·사라진 코드가 아니면) owner null 400·칸 참 409 → 다른 칸·다른 같이보기 작품이 씀 409 → 안 붙은
   * owner 422 {@code OTHER_TITLE}. 영화는 {@link #setMovieLink}.
   */
  public CowatchTitleResult setLink(SetTvingLinkCommand command) {
    LinkUpload shape =
        TvingUploadValidator.link(
            command.videoId(),
            command.ownerTvingTitleId(),
            command.runtimeSec(),
            command.openingSec(),
            command.recapSec(),
            command.version());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    LinkUpload upload = shape.requireKindShape(snapshot.title().getKind());
    snapshot
        .episode(command.cowatchEpisodeId())
        .orElseThrow(() -> CowatchException.episodeNotFound(titleId, command.cowatchEpisodeId()));
    if (snapshot.title().getKind() == TitleKind.MOVIE) {
      return setMovieLink(command, upload, extensionVersion, snapshot);
    }
    if (snapshot.attached(Provider.TVING).isEmpty()) {
      throw CowatchException.tvingInputRejected(
          TvingRejectReason.NO_ATTACHED_TITLE, null, "no tving title is attached");
    }

    String code = upload.videoId();
    List<Slot> slots = snapshot.slots(Provider.TVING);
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
    String owner = upload.ownerTvingTitleId();
    if (!ownerless) {
      if (owner == null) {
        throw CowatchException.invalidRequest(
            "ownerTvingTitleId is required unless videoId is the episode's auto or gone link");
      }
      if (slot.videoId() != null && !code.equals(slot.videoId())) {
        throw CowatchException.tvingEpisodeInUse("the target episode already has a link");
      }
    }
    boolean usedElsewhere =
        slots.stream().anyMatch(other -> other != slot && code.equals(other.videoId()));
    if (usedElsewhere
        || !reader.videoIdsUsedByOtherTitles(titleId, Provider.TVING, List.of(code)).isEmpty()) {
      throw CowatchException.tvingEpisodeInUse("the tving episode is already linked");
    }
    if (!ownerless && snapshot.attachedByExternalId(Provider.TVING, owner).isEmpty()) {
      throw CowatchException.tvingInputRejected(
          TvingRejectReason.OTHER_TITLE, null, "the episode belongs to another tving title");
    }

    CowatchTitleWriter.WriteOutcome outcome;
    try {
      outcome =
          writer.setManualLink(
              titleId,
              command.cowatchEpisodeId(),
              Provider.TVING,
              code,
              ownerless ? null : owner,
              new Media(upload.runtimeSec(), upload.opening(), upload.recap()),
              clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.TVING, null);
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

  /**
   * T7 링크 떼기 — 그 칸의 TVING 링크 행을 지운다. 빈 칸이면 무변경·이력 없음. 영화면 붙은 TVING 작품 행도 함께 떼고(FDH-409 SD-40) 이력은
   * {@code link_clear} 다음 {@code tving_detach}다.
   */
  public CowatchTitleResult clearLink(ClearTvingLinkCommand command) {
    CowatchTitleWriter.MovieClearOutcome outcome =
        writer.clearTvingLink(
            command.cowatchTitleId(), command.cowatchEpisodeId(), clock.instant());
    recorded(outcome.link(), command.actorName(), CowatchAuditActions.LINK_CLEAR, command);
    outcome
        .detached()
        .forEach(detached -> recordDetach(detached, command.actorName(), command.cowatchTitleId()));
    return withRegistration(outcome.result());
  }

  /**
   * T8 TVING 작품 떼기 — 그 작품 출처 링크 행(자동·직접·사라짐)을 지우고 OTT 작품 행을 soft delete한다. 경로는 {@code ^P\d{9}$}, 영화
   * 작품이면 영화 코드 {@code ^M\d{1,9}$}도 받는다(FDH-409 SD-40). 검사 순서: 경로 400 → (영화 코드면) 작품 404 → TV 작품의 영화
   * 코드 400 → 안 붙음 404.
   */
  public CowatchTitleResult detach(DetachTvingTitleCommand command) {
    String tvingTitleId = TvingUploadValidator.pathTitleId(command.tvingTitleId());
    if (TvingUploadValidator.isMovieId(tvingTitleId)
        && reader.tmdbKey(command.cowatchTitleId()).kind() != TitleKind.MOVIE) {
      throw CowatchException.invalidRequest(
          "tvingTitleId must match P followed by 9 digits for a tv title");
    }
    CowatchTitleWriter.WriteOutcome outcome =
        writer.detach(command.cowatchTitleId(), Provider.TVING, tvingTitleId, clock.instant());
    recordDetach(outcome, command.actorName(), command.cowatchTitleId());
    return withRegistration(outcome.result());
  }

  // ─────────────────────────── 내부 ───────────────────────────

  /**
   * T6 영화(FDH-409 SD-40) — 붙은 TVING 작품 행이 없으면 서버가 영화 코드로 만들고 직접 링크를 넣는다(이력 {@code tving_attach} 다음
   * {@code link_set}). 붙은 행이 같은 코드면 링크만 넣고 판은 바꾸지 않는다.
   *
   * <p>검사 순서: 다른 영화 코드가 붙음 422 {@code OTHER_TITLE} → 칸에 다른 코드 409 → 다른 같이보기 작품이 씀 409. 영화의 TVING
   * 상태는 「링크 있음/없음」 하나라 다른 코드로 바꾸려면 먼저 지운다(T7) — 그래서 칸 참보다 다른 작품을 먼저 본다.
   */
  private CowatchTitleResult setMovieLink(
      SetTvingLinkCommand command, LinkUpload upload, String extensionVersion, Snapshot snapshot) {
    long titleId = command.cowatchTitleId();
    String code = upload.videoId();
    if (!snapshot.attached(Provider.TVING).isEmpty()
        && snapshot.attachedByExternalId(Provider.TVING, code).isEmpty()) {
      throw CowatchException.tvingInputRejected(
          TvingRejectReason.OTHER_TITLE, null, "the movie already has another tving title");
    }
    List<Slot> slots = snapshot.slots(Provider.TVING);
    Slot slot =
        slots.stream()
            .filter(candidate -> candidate.episode().getId() == command.cowatchEpisodeId())
            .findFirst()
            .orElseThrow();
    if (slot.videoId() != null && !code.equals(slot.videoId())) {
      throw CowatchException.tvingEpisodeInUse("the target episode already has a link");
    }
    boolean usedElsewhere =
        slots.stream().anyMatch(other -> other != slot && code.equals(other.videoId()));
    if (usedElsewhere
        || !reader.videoIdsUsedByOtherTitles(titleId, Provider.TVING, List.of(code)).isEmpty()) {
      throw CowatchException.tvingEpisodeInUse("the tving episode is already linked");
    }

    CowatchTitleWriter.MovieLinkOutcome outcome;
    try {
      outcome =
          writer.setTvingMovieLink(
              titleId,
              command.cowatchEpisodeId(),
              code,
              upload.version(),
              new Media(upload.runtimeSec(), upload.opening(), upload.recap()),
              clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.TVING, null);
    }
    CowatchOttTitle created = outcome.created();
    if (created != null) {
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("tvingTitleId", created.getExternalId());
      detail.put("version", created.getVersion().name());
      detail.put("bundleCode", null);
      detail.put("startCowatchEpisodeId", null);
      detail.put("titleMismatch", false);
      // 링크는 뒤 link_set 줄이 남긴다 — 끼우기로 이은 회차는 없다.
      detail.put("linked", 0);
      detail.put("gone", List.of());
      detail.put("returned", List.of());
      detail.put("leftover", 0);
      detail.put("inUseSkipped", 0);
      auditTrail.succeeded(
          command.actorName(),
          CowatchAuditActions.TVING_ATTACH,
          titleId,
          outcome.link().label(),
          withCollector(detail, extensionVersion));
    }
    if (outcome.link().changed()) {
      auditTrail.succeeded(
          command.actorName(),
          CowatchAuditActions.LINK_SET,
          titleId,
          outcome.link().label(),
          withCollector(outcome.link().auditDetail(), extensionVersion));
    }
    return withRegistration(outcome.link().result());
  }

  /** T2~T5는 영화에 열지 않는다 — 422 {@code tving-input-rejected} {@code MOVIE}(PRD §2, FDH-409 SD-40). */
  private static void requireTv(Snapshot snapshot) {
    if (snapshot.title().getKind() == TitleKind.MOVIE) {
      throw CowatchException.tvingInputRejected(
          TvingRejectReason.MOVIE, null, "a movie title cannot have a tving title");
    }
  }

  /**
   * T2·T3 공통 검사를 지난 본문.
   *
   * @param mismatches 작품마다 제목 대조 결과, 요청 순
   */
  private record Prepared(
      List<TitleUpload> uploads,
      String extensionVersion,
      Snapshot snapshot,
      List<Boolean> mismatches) {

    Set<String> allVideoIds() {
      Set<String> ids = new HashSet<>();
      uploads.forEach(upload -> ids.addAll(upload.collected().videoIds()));
      return ids;
    }
  }

  /** 검사 순서(§3.2): 본문 400 → 작품 404 → 영화 422 {@code MOVIE} → 시작 회차 400 → 이미 붙음 409 → 판 409. */
  private Prepared prepare(long titleId, JsonNode titles, String version) {
    List<TitleUpload> uploads = TvingUploadValidator.titles(titles);
    String extensionVersion = ExtensionUploadValidator.extensionVersion(version);
    Snapshot snapshot = reader.snapshot(titleId);
    requireTv(snapshot);
    for (int index = 0; index < uploads.size(); index++) {
      Long start = uploads.get(index).startCowatchEpisodeId();
      if (start != null && snapshot.episode(start).isEmpty()) {
        throw CowatchException.invalidRequest(
            "titles[%d].startCowatchEpisodeId must be a live episode of this title"
                .formatted(index));
      }
    }
    for (TitleUpload upload : uploads) {
      String tvingTitleId = upload.collected().tvingTitleId();
      if (snapshot.attachedByExternalId(Provider.TVING, tvingTitleId).isPresent()) {
        throw CowatchException.tvingTitleAlreadyAttached(tvingTitleId);
      }
    }
    TvingVersion attachedVersion =
        CowatchTitleWriter.attachedVersion(snapshot.attached(Provider.TVING));
    if (attachedVersion != null && attachedVersion != uploads.getFirst().version()) {
      throw CowatchException.tvingVersionConflict(attachedVersion.name());
    }
    List<Boolean> mismatches =
        uploads.stream()
            .map(upload -> titleMismatch(upload.collected().title(), snapshot))
            .toList();
    return new Prepared(uploads, extensionVersion, snapshot, mismatches);
  }

  /** 붙은 TVING 작품을 붙인 순으로 지나며 커서를 다음 작품 자리에 둔다. */
  private static OttMerge.StartCursor replayedCursor(
      List<Slot> slots, List<CowatchOttTitle> attached) {
    OttMerge.StartCursor cursor = new OttMerge.StartCursor();
    for (CowatchOttTitle row : attached) {
      int start = cursor.startOf(OttMerge.indexOf(slots, row.getStartCowatchEpisodeId()));
      cursor.advance(start, OttMerge.lastSourceIndex(slots, row.getId()));
    }
    return cursor;
  }

  /** 제목 대조(§5.6) — 제목이 null이면 일치(경고 없음). */
  private boolean titleMismatch(String tvingTitle, Snapshot snapshot) {
    if (tvingTitle == null) {
      return false;
    }
    return !reader.startsWithNormalizedTitle(
        tvingTitle, snapshot.title().getTitleKo(), snapshot.title().getTitleEn());
  }

  /** 유일 위반이 짚는 작품 — 메시지에 코드가 있으면 그것, 없으면 첫 작품. */
  private static String conflictedTitleId(
      DataIntegrityViolationException exception, List<TvingAttach> requests) {
    Matcher matcher =
        TITLE_ID_IN_MESSAGE.matcher(String.valueOf(exception.getMostSpecificCause().getMessage()));
    while (matcher.find()) {
      String found = matcher.group();
      if (requests.stream().anyMatch(request -> request.tvingTitleId().equals(found))) {
        return found;
      }
    }
    return requests.getFirst().tvingTitleId();
  }

  /** 대조용 회차 제목 — 올린 회차 중 제목이 있는 것. 저장하지 않는다. */
  private static List<TvingCollectResult.EpisodeTitle> episodeTitles(
      List<CollectedTving> collected) {
    return collected.stream()
        .flatMap(title -> title.episodes().stream())
        .filter(episode -> episode.title() != null)
        .map(episode -> new TvingCollectResult.EpisodeTitle(episode.videoId(), episode.title()))
        .toList();
  }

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

  private void recorded(
      CowatchTitleWriter.WriteOutcome outcome,
      String actorName,
      String action,
      ClearTvingLinkCommand command) {
    if (outcome.changed()) {
      auditTrail.succeeded(
          actorName, action, command.cowatchTitleId(), outcome.label(), outcome.auditDetail());
    }
  }

  private void recordDetach(
      CowatchTitleWriter.WriteOutcome outcome, String actorName, long cowatchTitleId) {
    if (outcome.changed()) {
      auditTrail.succeeded(
          actorName,
          CowatchAuditActions.TVING_DETACH,
          cowatchTitleId,
          outcome.label(),
          outcome.auditDetail());
    }
  }

  private CowatchTitleResult withRegistration(CowatchTitleResult result) {
    if (result.anime() == null) {
      return result;
    }
    return result.withRegistrationTmdbId(animeReader.registrationTmdbId(result.anime().animeId()));
  }
}
