package com.yris.admin.cowatch.service;

import com.yris.admin.cowatch.dto.interdomain.command.AttachCoupangPlayTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearCoupangPlayLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachCoupangPlayTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshCoupangPlayCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportCoupangPlayRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetCoupangPlayLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CoupangPlayPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CoupangPlayCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.CoupangPlayPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.exception.CoupangPlayRejectReason;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.CoupangPlayUploadValidator.LinkUpload;
import com.yris.admin.cowatch.service.CoupangPlayUploadValidator.RefreshFailure;
import com.yris.admin.cowatch.service.CoupangPlayUploadValidator.TitleUpload;
import com.yris.admin.cowatch.service.CowatchTitleReader.Snapshot;
import com.yris.admin.cowatch.service.CowatchTitleWriter.CoupangPlayAttach;
import com.yris.admin.cowatch.service.CowatchTitleWriter.CoupangPlayAttachOutcome;
import com.yris.admin.cowatch.service.CowatchTitleWriter.CoupangPlayAttached;
import com.yris.admin.cowatch.service.OttMerge.Collected;
import com.yris.admin.cowatch.service.OttMerge.FillPlan;
import com.yris.admin.cowatch.service.OttMerge.Slot;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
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
 * 쿠팡플레이 수집 흐름 — 미리보기·붙이기·다시 수집·실패 보고·직접 넣기·떼기(cowatch-extension#66). TVING 흐름({@link
 * CowatchTvingService})을 본떴다.
 *
 * <p><strong>이 빈에는 트랜잭션이 없다.</strong> 검사 → 스냅샷 → {@link CowatchTitleWriter}(작품 행을 잠근 한 트랜잭션) → 커밋 뒤
 * 이력(넷플릭스·TVING 흐름과 같은 구조).
 *
 * <p><strong>쿠팡플레이는 부르지 않는다</strong>(TVING SD-10과 같음). 관리자 크롬의 어드민 확장이 모은 결과를 화면이 올리면 형식을
 * 검사해({@link CoupangPlayUploadValidator}) 합친다. 쿠팡플레이 제목은 미리보기·대조 응답에만 담고 DB·목록·이력에 남기지 않는다(NFR-3).
 * TVING과 달리 설정 값·판·묶음·구간이 없다 — 키가 필요 없고, 더빙판은 따로인 작품이며, 쿠팡 목록에 구간이 없다.
 *
 * <p>영화는 직접 넣기만 한다(계약서 §14, TVING 영화 SD-40과 같음) — 첫 직접 넣기가 쿠팡플레이 작품 행을 만들고 링크를 지우면 함께 뗀다.
 * 미리보기·붙이기·다시 수집·실패 보고는 영화에 422 {@code MOVIE}다.
 */
@Service
public class CowatchCoupangPlayService {

  /** 이력 {@code collector} — 쿠팡플레이 결과를 모은 것이 어드민 확장이다. */
  private static final String COLLECTOR_EXTENSION = "EXTENSION";

  /** 유일 위반 메시지의 쿠팡플레이 작품 UUID. */
  private static final Pattern TITLE_ID_IN_MESSAGE = CoupangPlayUploadValidator.UUID;

  private final CowatchTitleReader reader;
  private final CowatchTitleWriter writer;
  private final CowatchAnimeReader animeReader;
  private final CowatchAuditTrail auditTrail;
  private final Clock clock;

  public CowatchCoupangPlayService(
      CowatchTitleReader reader,
      CowatchTitleWriter writer,
      CowatchAnimeReader animeReader,
      CowatchAuditTrail auditTrail,
      Clock clock) {
    this.reader = reader;
    this.writer = writer;
    this.animeReader = animeReader;
    this.auditTrail = auditTrail;
    this.clock = clock;
  }

  /** 미리보기 — 고른 순서대로 §5.2로 끼웠을 때의 짝만 계산하고 쓰지 않는다. 화면은 이 {@code collected}를 들고 있다가 붙이기에 그대로 올린다. */
  public CoupangPlayPreviewResult preview(CoupangPlayPreviewQuery query) {
    Prepared prepared = prepare(query.cowatchTitleId(), query.titles(), query.extensionVersion());
    Snapshot snapshot = prepared.snapshot();
    List<Slot> slots = snapshot.slots(Provider.COUPANG_PLAY);
    int emptyEpisodeCount = OttMerge.fillableCount(slots);
    OttMerge.StartCursor cursor = replayedCursor(slots, snapshot.attached(Provider.COUPANG_PLAY));
    Set<String> used =
        reader.videoIdsUsedByOtherTitles(
            query.cowatchTitleId(), Provider.COUPANG_PLAY, prepared.allVideoIds());
    Instant now = clock.instant();

    List<CoupangPlayPreviewResult.Title> titles = new ArrayList<>();
    for (int index = 0; index < prepared.uploads().size(); index++) {
      TitleUpload upload = prepared.uploads().get(index);
      CollectedCoupangPlay collected = upload.collected();
      int start = cursor.startOf(OttMerge.indexOf(slots, upload.startCowatchEpisodeId()));
      FillPlan plan = OttMerge.planFill(slots, collected.videoIds(), used, start);
      OttMerge.simulate(slots, Provider.COUPANG_PLAY, plan, now);
      cursor.advance(start, plan.lastAssigned());
      titles.add(
          new CoupangPlayPreviewResult.Title(
              collected.coupangPlayTitleId(),
              Objects.requireNonNullElse(
                  collected.title(),
                  CowatchTitleAssembler.coupangPlayLabel(collected.coupangPlayTitleId())),
              prepared.mismatches().get(index),
              start < slots.size() ? slots.get(start).episode().getId() : null,
              plan.assignments().entrySet().stream()
                  .map(
                      pair ->
                          new CoupangPlayPreviewResult.Pair(
                              slots.get(pair.getKey()).episode().getId(), pair.getValue()))
                  .toList(),
              plan.leftovers().size(),
              plan.inUseSkipped()));
    }
    return new CoupangPlayPreviewResult(titles, emptyEpisodeCount);
  }

  /**
   * 붙이기 — 미리보기에 쓴 모은 결과 그대로 한 트랜잭션에서 모두 붙인다. 한 작품이라도 검사에 걸리면 전부 거절하고 아무것도 쓰지 않는다. 잠근 뒤 이미 붙음을 다시
   * 보고, 잠근 뒤 경합은 인덱스 이름으로 409다.
   */
  public CoupangPlayCollectResult attach(AttachCoupangPlayTitlesCommand command) {
    Prepared prepared =
        prepare(command.cowatchTitleId(), command.titles(), command.extensionVersion());
    List<CoupangPlayAttach> requests = new ArrayList<>();
    for (int index = 0; index < prepared.uploads().size(); index++) {
      TitleUpload upload = prepared.uploads().get(index);
      requests.add(
          new CoupangPlayAttach(
              upload.collected().coupangPlayTitleId(),
              upload.startCowatchEpisodeId(),
              prepared.mismatches().get(index),
              upload.collected().merged()));
    }
    long titleId = command.cowatchTitleId();
    CoupangPlayAttachOutcome outcome;
    try {
      outcome = writer.attachCoupangPlay(titleId, requests, clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(
          exception, Provider.COUPANG_PLAY, conflictedTitleId(exception, requests));
    }
    for (CoupangPlayAttached attached : outcome.titles()) {
      CoupangPlayAttach request = attached.request();
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("coupangPlayTitleId", request.coupangPlayTitleId());
      detail.put("startCowatchEpisodeId", request.startCowatchEpisodeId());
      detail.put("titleMismatch", request.titleMismatch());
      detail.put("linked", attached.linked());
      detail.put("gone", List.of());
      detail.put("returned", List.of());
      detail.put("leftover", attached.leftover());
      detail.put("inUseSkipped", attached.inUseSkipped());
      auditTrail.succeeded(
          command.actorName(),
          CowatchAuditActions.COUPANG_PLAY_ATTACH,
          titleId,
          outcome.label(),
          withCollector(detail, prepared.extensionVersion()));
    }
    return new CoupangPlayCollectResult(
        withRegistration(outcome.result()),
        outcome.summary(),
        episodeTitles(prepared.uploads().stream().map(TitleUpload::collected).toList()));
  }

  /**
   * 다시 수집 — 붙인 순서대로 작품마다 사라짐 → 돌아옴 → 채우기를 하고 쿠팡플레이 상태 행만 성공으로 바꾼다. 지금 붙은 작품이 하나라도 {@code
   * collected}에 없으면 400, 붙지 않은 작품은 무시한다. 붙은 작품이 없으면 200과 빈 {@code summary}이며 쓰기·이력이 없다.
   *
   * <p>영화는 다시 수집하지 않는다 — 직접 넣은 영화 링크가 있어도 422 {@code MOVIE}다(계약서 §14). 검사 순서: 본문 400 → 작품 404 → 영화
   * 422.
   */
  public CoupangPlayCollectResult refresh(RefreshCoupangPlayCommand command) {
    List<CollectedCoupangPlay> uploaded =
        CoupangPlayUploadValidator.refreshCollected(command.collected());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    requireTv(snapshot);
    List<CowatchOttTitle> attached = snapshot.attached(Provider.COUPANG_PLAY);
    if (attached.isEmpty()) {
      return new CoupangPlayCollectResult(
          withRegistration(reader.detail(titleId)),
          NetflixCollectResult.Summary.empty(),
          List.of());
    }
    Map<String, CollectedCoupangPlay> byTitleId = new HashMap<>();
    uploaded.forEach(collected -> byTitleId.put(collected.coupangPlayTitleId(), collected));
    Map<Long, Collected> collectedByRef = new LinkedHashMap<>();
    for (CowatchOttTitle row : attached) {
      CollectedCoupangPlay collected = byTitleId.get(row.getExternalId());
      if (collected == null) {
        throw CowatchException.invalidRequest(
            "collected must include every attached coupang play title");
      }
      collectedByRef.put(row.getId(), collected.merged());
    }

    CowatchTitleWriter.OttOutcome outcome;
    try {
      outcome =
          writer.refresh(
              titleId, Provider.COUPANG_PLAY, collectedByRef, clock.instant(), command.actorName());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.COUPANG_PLAY, null);
    }
    if (!outcome.changed()) {
      return new CoupangPlayCollectResult(
          withRegistration(outcome.result()), outcome.summary(), List.of());
    }
    auditTrail.succeeded(
        command.actorName(),
        CowatchAuditActions.COUPANG_PLAY_REFRESH,
        titleId,
        outcome.label(),
        withCollector(summaryDetail(outcome.summary()), extensionVersion));
    return new CoupangPlayCollectResult(
        withRegistration(outcome.result()), outcome.summary(), episodeTitles(uploaded));
  }

  /**
   * 다시 수집 실패 보고 — 쿠팡플레이 상태 행에만 사유·시각을 남긴다. 회차·링크·다른 OTT 상태 행은 그대로다.
   *
   * <p>검사 순서: 본문 400 → 작품 404 → 영화 422 {@code MOVIE}(계약서 §14) → 쿠팡플레이 작품 없음 400 → 보고 작품이 안 붙음 400.
   */
  public CowatchTitleResult reportRefreshFailure(ReportCoupangPlayRefreshFailureCommand command) {
    RefreshFailure failure =
        CoupangPlayUploadValidator.refreshFailure(
            command.code(), command.reason(), command.coupangPlayTitleId());
    String extensionVersion = ExtensionUploadValidator.extensionVersion(command.extensionVersion());
    long titleId = command.cowatchTitleId();
    Snapshot snapshot = reader.snapshot(titleId);
    requireTv(snapshot);
    if (snapshot.attached(Provider.COUPANG_PLAY).isEmpty()) {
      throw CowatchException.invalidRequest("no coupang play title is attached");
    }
    if (failure.coupangPlayTitleId() != null
        && snapshot
            .attachedByExternalId(Provider.COUPANG_PLAY, failure.coupangPlayTitleId())
            .isEmpty()) {
      throw CowatchException.invalidRequest("coupangPlayTitleId is not attached");
    }

    Map<String, Object> extra = new LinkedHashMap<>();
    if (failure.coupangPlayTitleId() != null) {
      extra.put("coupangPlayTitleId", failure.coupangPlayTitleId());
    }
    if (failure.reason() != null) {
      extra.put("reason", failure.reason().name());
    }
    String label =
        writer.recordOttFailure(
            titleId,
            Provider.COUPANG_PLAY,
            failure.code(),
            failure.message(),
            clock.instant(),
            command.actorName());
    auditTrail.failed(
        command.actorName(),
        CowatchAuditActions.COUPANG_PLAY_REFRESH,
        titleId,
        label,
        Provider.COUPANG_PLAY.name(),
        failure.code(),
        withCollector(extra, extensionVersion));
    return withRegistration(reader.detail(titleId));
  }

  /**
   * 링크 직접 넣기 — 소속 작품·길이는 확장이 확인해 올린 값이다. 그 칸의 지금 자동 코드나 사라진 코드와 같으면 소속 작품 없이 출처 그대로 직접 링크로 쓴다. 이미
   * 같은 코드의 직접 링크면 무변경이다.
   *
   * <p>검사 순서(TVING T6과 같음): 본문 400 → 작품 404 → 작품 종류별 본문 400 → 회차 404 → 쿠팡플레이 작품 없음 422 {@code
   * NO_ATTACHED_TITLE} → (자동·사라진 코드가 아니면) owner null 400·칸 참 409 → 다른 칸·다른 같이보기 작품이 씀 409 → 안 붙은
   * owner 422 {@code OTHER_TITLE}. 영화는 {@link #setMovieLink}.
   */
  public CowatchTitleResult setLink(SetCoupangPlayLinkCommand command) {
    LinkUpload shape =
        CoupangPlayUploadValidator.link(
            command.videoId(), command.ownerCoupangPlayTitleId(), command.runtimeSec());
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
    if (snapshot.attached(Provider.COUPANG_PLAY).isEmpty()) {
      throw CowatchException.coupangPlayInputRejected(
          CoupangPlayRejectReason.NO_ATTACHED_TITLE, null, "no coupang play title is attached");
    }

    String code = upload.videoId();
    List<Slot> slots = snapshot.slots(Provider.COUPANG_PLAY);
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
    String owner = upload.ownerCoupangPlayTitleId();
    if (!ownerless) {
      if (owner == null) {
        throw CowatchException.invalidRequest(
            "ownerCoupangPlayTitleId is required unless videoId is the episode's auto or gone"
                + " link");
      }
      if (slot.videoId() != null && !code.equals(slot.videoId())) {
        throw CowatchException.coupangPlayEpisodeInUse("the target episode already has a link");
      }
    }
    boolean usedElsewhere =
        slots.stream().anyMatch(other -> other != slot && code.equals(other.videoId()));
    if (usedElsewhere
        || !reader
            .videoIdsUsedByOtherTitles(titleId, Provider.COUPANG_PLAY, List.of(code))
            .isEmpty()) {
      throw CowatchException.coupangPlayEpisodeInUse("the coupang play episode is already linked");
    }
    if (!ownerless && snapshot.attachedByExternalId(Provider.COUPANG_PLAY, owner).isEmpty()) {
      throw CowatchException.coupangPlayInputRejected(
          CoupangPlayRejectReason.OTHER_TITLE,
          null,
          "the episode belongs to another coupang play title");
    }

    CowatchTitleWriter.WriteOutcome outcome;
    try {
      outcome =
          writer.setManualLink(
              titleId,
              command.cowatchEpisodeId(),
              Provider.COUPANG_PLAY,
              code,
              ownerless ? null : owner,
              new Media(upload.runtimeSec(), null, null),
              clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.COUPANG_PLAY, null);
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
   * 링크 떼기 — 그 칸의 쿠팡플레이 링크 행을 지운다. 빈 칸이면 무변경·이력 없음. 영화면 붙은 쿠팡플레이 작품 행도 함께 떼고(계약서 §14) 이력은 {@code
   * link_clear} 다음 {@code coupang_play_detach}다.
   */
  public CowatchTitleResult clearLink(ClearCoupangPlayLinkCommand command) {
    CowatchTitleWriter.MovieClearOutcome outcome =
        writer.clearCoupangPlayLink(
            command.cowatchTitleId(), command.cowatchEpisodeId(), clock.instant());
    if (outcome.link().changed()) {
      auditTrail.succeeded(
          command.actorName(),
          CowatchAuditActions.LINK_CLEAR,
          command.cowatchTitleId(),
          outcome.link().label(),
          outcome.link().auditDetail());
    }
    outcome
        .detached()
        .forEach(detached -> recordDetach(detached, command.actorName(), command.cowatchTitleId()));
    return withRegistration(outcome.result());
  }

  /**
   * 작품 떼기 — 그 작품 출처 링크 행(자동·직접·사라짐)을 지우고 OTT 작품 행을 soft delete한다. 영화 작품도 같은 경로로 뗀다(영화 UUID, 계약서
   * §14).
   */
  public CowatchTitleResult detach(DetachCoupangPlayTitleCommand command) {
    String coupangPlayTitleId =
        CoupangPlayUploadValidator.pathTitleId(command.coupangPlayTitleId());
    CowatchTitleWriter.WriteOutcome outcome =
        writer.detach(
            command.cowatchTitleId(), Provider.COUPANG_PLAY, coupangPlayTitleId, clock.instant());
    recordDetach(outcome, command.actorName(), command.cowatchTitleId());
    return withRegistration(outcome.result());
  }

  // ─────────────────────────── 내부 ───────────────────────────

  /**
   * 영화 직접 넣기(계약서 §14) — 붙은 쿠팡플레이 작품 행이 없으면 서버가 영화 UUID로 만들고 직접 링크를 넣는다(이력 {@code
   * coupang_play_attach} 다음 {@code link_set}). 붙은 행이 같은 UUID면 링크만 넣는다.
   *
   * <p>검사 순서: 다른 영화 UUID가 붙음 422 {@code OTHER_TITLE} → 칸에 다른 코드 409 → 다른 같이보기 작품이 씀 409. 영화의 쿠팡플레이
   * 상태는 「링크 있음/없음」 하나라 다른 UUID로 바꾸려면 먼저 지운다 — 그래서 칸 참보다 다른 작품을 먼저 본다(TVING 영화와 같음).
   */
  private CowatchTitleResult setMovieLink(
      SetCoupangPlayLinkCommand command,
      LinkUpload upload,
      String extensionVersion,
      Snapshot snapshot) {
    long titleId = command.cowatchTitleId();
    String code = upload.videoId();
    if (!snapshot.attached(Provider.COUPANG_PLAY).isEmpty()
        && snapshot.attachedByExternalId(Provider.COUPANG_PLAY, code).isEmpty()) {
      throw CowatchException.coupangPlayInputRejected(
          CoupangPlayRejectReason.OTHER_TITLE,
          null,
          "the movie already has another coupang play title");
    }
    List<Slot> slots = snapshot.slots(Provider.COUPANG_PLAY);
    Slot slot =
        slots.stream()
            .filter(candidate -> candidate.episode().getId() == command.cowatchEpisodeId())
            .findFirst()
            .orElseThrow();
    if (slot.videoId() != null && !code.equals(slot.videoId())) {
      throw CowatchException.coupangPlayEpisodeInUse("the target episode already has a link");
    }
    boolean usedElsewhere =
        slots.stream().anyMatch(other -> other != slot && code.equals(other.videoId()));
    if (usedElsewhere
        || !reader
            .videoIdsUsedByOtherTitles(titleId, Provider.COUPANG_PLAY, List.of(code))
            .isEmpty()) {
      throw CowatchException.coupangPlayEpisodeInUse("the coupang play episode is already linked");
    }

    CowatchTitleWriter.MovieLinkOutcome outcome;
    try {
      outcome =
          writer.setCoupangPlayMovieLink(
              titleId,
              command.cowatchEpisodeId(),
              code,
              new Media(upload.runtimeSec(), null, null),
              clock.instant());
    } catch (DataIntegrityViolationException exception) {
      throw OttWriteConflicts.of(exception, Provider.COUPANG_PLAY, null);
    }
    CowatchOttTitle created = outcome.created();
    if (created != null) {
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("coupangPlayTitleId", created.getExternalId());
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
          CowatchAuditActions.COUPANG_PLAY_ATTACH,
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

  /** 미리보기·붙이기·다시 수집·실패 보고는 영화에 열지 않는다 — 422 {@code coupang-play-input-rejected} {@code MOVIE}. */
  private static void requireTv(Snapshot snapshot) {
    if (snapshot.title().getKind() == TitleKind.MOVIE) {
      throw CowatchException.coupangPlayInputRejected(
          CoupangPlayRejectReason.MOVIE, null, "a movie title cannot have a coupang play title");
    }
  }

  private void recordDetach(
      CowatchTitleWriter.WriteOutcome outcome, String actorName, long cowatchTitleId) {
    if (outcome.changed()) {
      auditTrail.succeeded(
          actorName,
          CowatchAuditActions.COUPANG_PLAY_DETACH,
          cowatchTitleId,
          outcome.label(),
          outcome.auditDetail());
    }
  }

  /**
   * 미리보기·붙이기 공통 검사를 지난 본문.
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

  /** 검사 순서: 본문 400 → 작품 404 → 영화 422 {@code MOVIE} → 시작 회차 400 → 이미 붙음 409. 판 검사는 없다. */
  private Prepared prepare(long titleId, JsonNode titles, String version) {
    List<TitleUpload> uploads = CoupangPlayUploadValidator.titles(titles);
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
      String coupangPlayTitleId = upload.collected().coupangPlayTitleId();
      if (snapshot.attachedByExternalId(Provider.COUPANG_PLAY, coupangPlayTitleId).isPresent()) {
        throw CowatchException.coupangPlayTitleAlreadyAttached(coupangPlayTitleId);
      }
    }
    List<Boolean> mismatches =
        uploads.stream()
            .map(upload -> titleMismatch(upload.collected().title(), snapshot))
            .toList();
    return new Prepared(uploads, extensionVersion, snapshot, mismatches);
  }

  /** 붙은 쿠팡플레이 작품을 붙인 순으로 지나며 커서를 다음 작품 자리에 둔다. */
  private static OttMerge.StartCursor replayedCursor(
      List<Slot> slots, List<CowatchOttTitle> attached) {
    OttMerge.StartCursor cursor = new OttMerge.StartCursor();
    for (CowatchOttTitle row : attached) {
      int start = cursor.startOf(OttMerge.indexOf(slots, row.getStartCowatchEpisodeId()));
      cursor.advance(start, OttMerge.lastSourceIndex(slots, row.getId()));
    }
    return cursor;
  }

  /** 제목 대조(TVING §5.6과 같은 규칙) — 제목이 null이면 일치(경고 없음). */
  private boolean titleMismatch(String coupangPlayTitle, Snapshot snapshot) {
    if (coupangPlayTitle == null) {
      return false;
    }
    return !reader.startsWithNormalizedTitle(
        coupangPlayTitle, snapshot.title().getTitleKo(), snapshot.title().getTitleEn());
  }

  /** 유일 위반이 짚는 작품 — 메시지에 UUID가 있으면 그것, 없으면 첫 작품. */
  private static String conflictedTitleId(
      DataIntegrityViolationException exception, List<CoupangPlayAttach> requests) {
    Matcher matcher =
        TITLE_ID_IN_MESSAGE.matcher(String.valueOf(exception.getMostSpecificCause().getMessage()));
    while (matcher.find()) {
      String found = matcher.group();
      if (requests.stream().anyMatch(request -> request.coupangPlayTitleId().equals(found))) {
        return found;
      }
    }
    return requests.getFirst().coupangPlayTitleId();
  }

  /** 대조용 회차 제목 — 올린 회차 중 제목이 있는 것. 저장하지 않는다. */
  private static List<CoupangPlayCollectResult.EpisodeTitle> episodeTitles(
      List<CollectedCoupangPlay> collected) {
    return collected.stream()
        .flatMap(title -> title.episodes().stream())
        .filter(episode -> episode.title() != null)
        .map(
            episode ->
                new CoupangPlayCollectResult.EpisodeTitle(episode.videoId(), episode.title()))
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

  private CowatchTitleResult withRegistration(CowatchTitleResult result) {
    if (result.anime() == null) {
      return result;
    }
    return result.withRegistrationTmdbId(animeReader.registrationTmdbId(result.anime().animeId()));
  }
}
