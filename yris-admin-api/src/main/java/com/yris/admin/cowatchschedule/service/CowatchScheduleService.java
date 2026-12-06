package com.yris.admin.cowatchschedule.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.common.config.CowatchScheduleProperties;
import com.yris.admin.cowatchbot.service.UuidV7;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CancelCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CreateCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleResult;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleCatalog;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleEpisode;
import com.yris.admin.cowatchschedule.service.ScheduleCatalogReader.ScheduleTitle;
import com.yris.admin.cowatchschedule.service.ScheduleSlotRequestValidator.SlotRequest;
import com.yris.admin.cowatchschedule.service.ScheduleSlotStore.CancelOutcome;
import com.yris.admin.member.dto.interdomain.result.MemberProfileResult;
import com.yris.admin.member.service.MemberReader;
import jakarta.persistence.PersistenceException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 같이보기 편성표 — 이번 주 조회, 운영 편성 넣기·취소(편성표 계약 v2 「admin-api가 따를 것」). cowatch-api 내부 API 없이 {@code
 * yris_cowatch.schedule_slot}을 직접 읽고 쓴다.
 *
 * <p><strong>트랜잭션이 없다</strong>. 편성·작품 읽기는 {@link ScheduleSlotReader}·{@link ScheduleCatalogReader},
 * 회원 이름은 {@link MemberReader}, 쓰기는 {@link ScheduleSlotStore}가 스스로 선언한다. 감사는 쓰기가 커밋된 뒤 트랜잭션 밖에서 한 번
 * 남긴다 — 실패는 {@link AuditRecorder}가 삼킨다.
 *
 * <p>DB 실패는 그대로 던진다 — 컨트롤러 advice 가 503 {@code upstream-unavailable}로 접는다. 넣기에서 표 제약이 막은 것(겹침·30분
 * 단위·길이·주 시작 값·외래키)만 슬러그로 번역한다({@link ScheduleSlotWriteErrors}).
 */
@Service
public class CowatchScheduleService {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchScheduleService.class);

  private final ScheduleSlotReader slotReader;
  private final ScheduleCatalogReader catalogReader;
  private final ScheduleSlotStore store;
  private final MemberReader memberReader;
  private final AssetUrlAssembler assetUrlAssembler;
  private final AuditRecorder auditRecorder;
  private final UuidV7 uuidV7;
  private final CowatchScheduleProperties properties;
  private final Clock clock;

  public CowatchScheduleService(
      ScheduleSlotReader slotReader,
      ScheduleCatalogReader catalogReader,
      ScheduleSlotStore store,
      MemberReader memberReader,
      AssetUrlAssembler assetUrlAssembler,
      AuditRecorder auditRecorder,
      UuidV7 uuidV7,
      CowatchScheduleProperties properties,
      Clock clock) {
    this.slotReader = slotReader;
    this.catalogReader = catalogReader;
    this.store = store;
    this.memberReader = memberReader;
    this.assetUrlAssembler = assetUrlAssembler;
    this.auditRecorder = auditRecorder;
    this.uuidV7 = uuidV7;
    this.properties = properties;
    this.clock = clock;
  }

  // ─────────────────────────── 조회 ───────────────────────────

  /**
   * 이번 주 편성표 — 취소 안 된 편성 중 이번 주에 시작했거나 아직 안 끝난 것, 시작 시각 순. 작품 이름·포스터·회차 번호·회원 닉네임을 붙인다. 감사를 남기지
   * 않는다.
   */
  public CowatchScheduleResult week() {
    Instant now = clock.instant();
    ScheduleWeek week = ScheduleWeek.of(now);
    List<ScheduleBoardSlot> slots = slotReader.week(week.start(), week.end(), now);
    Map<Long, ScheduleTitle> titles =
        catalogReader.titles(slots.stream().map(ScheduleBoardSlot::cowatchTitleId).toList());
    Map<Long, ScheduleEpisode> episodes =
        catalogReader.episodes(
            slots.stream()
                .flatMap(
                    slot -> Stream.of(slot.startCowatchEpisodeId(), slot.endCowatchEpisodeId()))
                .toList());
    Map<UUID, MemberProfileResult> profiles = profiles(slots);
    return new CowatchScheduleResult(
        week.start(),
        week.end(),
        slots.stream()
            .map(
                slot ->
                    slot(
                        slot,
                        titles.get(slot.cowatchTitleId()),
                        episodes,
                        slot.scheduledBy() == null ? null : profiles.get(slot.scheduledBy()),
                        now))
            .toList());
  }

  private Map<UUID, MemberProfileResult> profiles(List<ScheduleBoardSlot> slots) {
    List<UUID> uids =
        slots.stream()
            .map(ScheduleBoardSlot::scheduledBy)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    Map<UUID, MemberProfileResult> profiles = new LinkedHashMap<>();
    if (!uids.isEmpty()) {
      memberReader.findProfiles(uids).forEach(profile -> profiles.put(profile.uid(), profile));
    }
    return profiles;
  }

  // ─────────────────────────── 넣기 ───────────────────────────

  /**
   * 운영 편성 넣기 — 본문 형식(400) → 시작 시각(422 start-invalid) → 작품(422 anime-unavailable) → 회차 범위(422
   * episode-invalid) → INSERT(표 제약 번역) → 감사. 끝 시각은 시작 + 범위 안 러닝타임 합이다.
   */
  public CowatchScheduleSlotResult create(CreateCowatchScheduleSlotCommand command) {
    SlotRequest request = ScheduleSlotRequestValidator.create(command.body());
    Instant now = clock.instant();
    ScheduleSlotRules.checkStart(request.startsAt(), now, properties.minLead());
    Optional<ScheduleCatalog> catalog = catalogReader.catalog(request.cowatchTitleId());
    ScheduleSlotRules.EpisodeRange range =
        ScheduleSlotRules.range(
            catalog,
            request.startCowatchEpisodeId(),
            request.endCowatchEpisodeId(),
            request.provider());

    ScheduleBoardSlot slot =
        new ScheduleBoardSlot(
            uuidV7.next(now),
            request.startsAt(),
            request.startsAt().plusSeconds(range.totalSec()),
            request.cowatchTitleId(),
            request.startCowatchEpisodeId(),
            request.endCowatchEpisodeId(),
            null,
            null,
            request.provider());
    try {
      store.insert(slot, ScheduleWeek.of(slot.startsAt()).start(), now);
    } catch (DataAccessException | PersistenceException exception) {
      // 표 제약이 막은 것만 슬러그로 바꾼다. 나머지(연결·권한 등)는 그대로 던져 503 이다.
      Optional<CowatchScheduleException> rejected = ScheduleSlotWriteErrors.translate(exception);
      if (rejected.isPresent()) {
        LOG.info(
            "운영 편성 넣기 — 표 제약이 막았다. slug={} detail={}",
            rejected.get().getErrorCode().getSlug(),
            rejected.get().getMessage());
        throw rejected.get();
      }
      throw exception;
    }

    Map<String, Object> detail = auditDetail(slot);
    detail.put("startCowatchEpisodeId", slot.startCowatchEpisodeId());
    detail.put("endCowatchEpisodeId", slot.endCowatchEpisodeId());
    audit(ScheduleSlotAuditActions.CREATE, slot.id(), detail, command.actorName());
    LOG.info("운영 편성 넣기 — slotId={} actor={}", slot.id(), command.actorName());

    Map<Long, ScheduleEpisode> episodes = new LinkedHashMap<>();
    episodes.put(range.start().cowatchEpisodeId(), range.start());
    episodes.put(range.end().cowatchEpisodeId(), range.end());
    return slot(slot, catalog.get().title(), episodes, null, now);
  }

  // ─────────────────────────── 취소 ───────────────────────────

  /**
   * 운영 편성 취소 — 계약의 조건부 UPDATE(행은 지우지 않고 {@code cancelled_at}을 채운다). 못 했으면 404 not-found(없음·이미
   * 취소·UUID 꼴 아님) → 409 not-operator(회원 편성) → 409 opened(방 이어짐·마감 지남·경합) 순으로 답한다.
   */
  public void cancel(CancelCowatchScheduleSlotCommand command) {
    UUID slotId = parse(command.slotId()).orElseThrow(CowatchScheduleException::slotNotFound);
    Instant now = clock.instant();
    CancelOutcome outcome = store.cancel(slotId, now, now.plus(properties.openLead()));
    switch (outcome.kind()) {
      case NOT_FOUND -> throw CowatchScheduleException.slotNotFound();
      case NOT_OPERATOR -> throw CowatchScheduleException.slotNotOperator();
      case OPENED -> throw CowatchScheduleException.slotOpened();
      case CANCELLED -> {
        audit(
            ScheduleSlotAuditActions.CANCEL,
            slotId,
            auditDetail(outcome.slot()),
            command.actorName());
        LOG.info("운영 편성 취소 — slotId={} actor={}", slotId, command.actorName());
      }
    }
  }

  /** 정식 UUID 표기만 — {@link UUID#fromString}이 받는 짧은 꼴({@code 1-1-1-1-1})은 받지 않는다. */
  static Optional<UUID> parse(String text) {
    if (text == null || text.length() != 36) {
      return Optional.empty();
    }
    try {
      UUID uuid = UUID.fromString(text);
      return uuid.toString().equalsIgnoreCase(text) ? Optional.of(uuid) : Optional.empty();
    } catch (IllegalArgumentException exception) {
      return Optional.empty();
    }
  }

  // ─────────────────────────── 조립 ───────────────────────────

  /**
   * 편성 한 칸 — 상태·취소 가능은 시각만으로 계산한다.
   *
   * @param title 지우지 않은 작품 — 없으면 null(이름·포스터 null)
   * @param episodes 지우지 않은 회차 — 범위 양 끝이 그 작품 회차가 아니면 번호 null
   * @param profile 편성한 회원 — 운영 편성이거나 못 읽었으면 null
   */
  CowatchScheduleSlotResult slot(
      ScheduleBoardSlot slot,
      ScheduleTitle title,
      Map<Long, ScheduleEpisode> episodes,
      MemberProfileResult profile,
      Instant now) {
    Instant opensAt = slot.startsAt().minus(properties.openLead());
    return new CowatchScheduleSlotResult(
        slot.id(),
        slot.startsAt(),
        slot.endsAt(),
        opensAt,
        new CowatchScheduleSlotResult.Anime(
            slot.cowatchTitleId(),
            title == null || title.titleKo() == null || title.titleKo().isBlank()
                ? null
                : title.titleKo().strip(),
            title == null ? null : assetUrlAssembler.absoluteOrNull(title.coverAssetKey())),
        new CowatchScheduleSlotResult.EpisodeRange(
            episode(slot.startCowatchEpisodeId(), slot.cowatchTitleId(), episodes),
            episode(slot.endCowatchEpisodeId(), slot.cowatchTitleId(), episodes)),
        slot.scheduledBy() == null
            ? null
            : new CowatchScheduleSlotResult.ScheduledBy(
                slot.scheduledBy(),
                profile == null ? null : profile.nickname(),
                profile == null ? null : profile.nicknameCode()),
        ScheduleSlotRules.status(now, opensAt, slot.startsAt(), slot.endsAt()),
        ScheduleSlotRules.roomId(slot.roomUid()),
        ScheduleSlotRules.deletable(slot, now, opensAt),
        slot.provider().name());
  }

  private static CowatchScheduleSlotResult.Episode episode(
      long cowatchEpisodeId, long cowatchTitleId, Map<Long, ScheduleEpisode> episodes) {
    ScheduleEpisode episode = episodes.get(cowatchEpisodeId);
    boolean known = episode != null && episode.cowatchTitleId() == cowatchTitleId;
    return new CowatchScheduleSlotResult.Episode(
        cowatchEpisodeId,
        known ? episode.seasonNumber() : null,
        known ? episode.episodeNumber() : null);
  }

  // ─────────────────────────── 감사 ───────────────────────────

  private static Map<String, Object> auditDetail(ScheduleBoardSlot slot) {
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("slotId", slot.id().toString());
    detail.put("cowatchTitleId", slot.cowatchTitleId());
    detail.put("startsAt", slot.startsAt().toString());
    detail.put("endsAt", slot.endsAt().toString());
    return detail;
  }

  /** 감사 한 줄 — 트랜잭션 밖. {@code target_id}는 비우고 {@code target_label}이 편성 ID 다. */
  private void audit(String action, UUID slotId, Map<String, Object> detail, String actorName) {
    auditRecorder.record(
        new RecordAuditCommand(
            actorName,
            action,
            ScheduleSlotAuditActions.TARGET_TYPE,
            null,
            slotId.toString(),
            detail));
  }
}
