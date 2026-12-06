package com.yris.cowatch.schedule.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.EpisodeLink;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.exception.YrisException;
import com.yris.cowatch.common.id.UuidV7;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.room.service.RoomIds;
import com.yris.cowatch.schedule.dto.interdomain.command.CancelScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.command.CreateScheduleSlotCommand;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleResult;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult.ScheduledBy;
import com.yris.cowatch.schedule.dto.interdomain.result.ScheduleSlotResult.Status;
import com.yris.cowatch.schedule.repository.ScheduleSlotRepository;
import com.yris.cowatch.schedule.repository.ScheduleSlotRow;
import com.yris.cowatch.schedule.repository.WeekSlot;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 편성표 조회와 회원 편성 넣기·취소(편성표 계약). 시간 값(편성 마감·취소 마감·길이 상한)은 {@link ScheduleProperties}에서 받는다.
 *
 * <p>넣기 검사 순서: 시스템 계정 → 시작 시각 → 작품 지원 → 회차 범위(링크·러닝타임·길이 상한) → 회원 주 한도 → 겹침 → 넣기. 인증(401)과 형식(400)은
 * 컨트롤러 인자 해석이 먼저 본다. 한도·겹침은 미리 확인하고, 그 사이 끼어든 동시 요청은 DB 제약이 막아 같은 슬러그로 답한다. 넣기는 한 문장이라 트랜잭션을 두지
 * 않는다. 한도·겹침은 취소 안 된 편성만 센다 — 취소하면 자리가 돌아온다.
 *
 * <p>취소 검사 순서: 시스템 계정 → 편성 있음(UUID 꼴·취소 안 됨) → 내 편성 → 이어진 방 없음·취소 마감 전. 편성 행을 잠그고 판정해 같은 편성의 봇 잇기와
 * 겹쳐도 하나만 이긴다.
 *
 * <p>상태는 표에 두지 않고 조회 때 계산한다. 이어진 방의 상태·종료 사유는 편성 조회 쿼리가 방 표에서 함께 읽는다 — 방 도메인 빈을 부르지 않는다(방이 편성을
 * 부른다). 넣기·취소 판정마다 INFO 한 줄({@code schedule.slot.create}·{@code schedule.slot.cancel})을 남긴다.
 */
@Slf4j
@Service
public class ScheduleService {

  /** 작품이 지원 목록에서 빠졌을 때의 작품명 — 늘 객체로 싣고 두 언어를 null로 둔다(방 응답과 같다). */
  private static final AnimeTitle UNKNOWN_TITLE = new AnimeTitle(null, null);

  private static final int SECONDS_PER_MINUTE = 60;

  private final ScheduleSlotRepository slots;
  private final CatalogClient catalog;
  private final DisplayNameResolver displayNames;
  private final AssetUrlFactory assets;
  private final Clock clock;
  private final ScheduleProperties properties;

  public ScheduleService(
      ScheduleSlotRepository slots,
      CatalogClient catalog,
      DisplayNameResolver displayNames,
      AssetUrlFactory assets,
      Clock clock,
      ScheduleProperties properties) {
    this.slots = slots;
    this.catalog = catalog;
    this.displayNames = displayNames;
    this.assets = assets;
    this.clock = clock;
    this.properties = properties;
  }

  /**
   * 이번 주 편성표 — 이번 주에 시작한 편성과, 지난 주에 시작해 아직 안 끝난 편성을 시작 시각 순으로.
   *
   * <p>작품은 편성마다가 아니라 작품마다 한 번 조회하고, 닉네임은 한 번에 푼다. 닉네임을 풀지 못하면 칸 안 값을 null로 둔다.
   */
  public ScheduleResult week() {
    Instant now = clock.instant();
    ScheduleWeek week = ScheduleWeek.of(now);
    List<WeekSlot> rows = slots.findWeek(week.start(), week.end(), now);

    Map<Long, Optional<SupportedTitle>> titles = new HashMap<>();
    Set<UUID> members = new LinkedHashSet<>();
    for (WeekSlot row : rows) {
      titles.computeIfAbsent(row.slot().cowatchTitleId(), catalog::findSupportedTitle);
      if (row.slot().scheduledBy() != null) {
        members.add(row.slot().scheduledBy());
      }
    }
    Map<UUID, DisplayName> names = resolve(members);
    return new ScheduleResult(
        week.start(),
        week.end(),
        rows.stream()
            .map(
                row ->
                    slot(
                        row.slot(),
                        titles.get(row.slot().cowatchTitleId()),
                        names,
                        status(row, now)))
            .toList());
  }

  /**
   * 편성 하나를 넣는다.
   *
   * @return 넣은 편성 — 상태는 {@code SCHEDULED}
   * @throws ScheduleException {@code system-account-forbidden} · {@code slot-start-invalid} ·
   *     {@code slot-limit} · {@code slot-overlap}
   * @throws RoomAccessException {@code anime-not-supported} · {@code episode-range-invalid} — 방
   *     만들기와 같은 슬러그
   */
  public ScheduleSlotResult create(CreateScheduleSlotCommand command) {
    String result = null;
    UUID slotId = null;
    try {
      if (command.usage().systemAccount()) {
        throw new ScheduleException(ScheduleErrorCode.SYSTEM_ACCOUNT_FORBIDDEN);
      }
      Instant now = clock.instant();
      Instant startsAt = command.startsAt();
      requireStart(startsAt, now);
      SupportedTitle title =
          catalog
              .findSupportedTitle(command.cowatchTitleId())
              .orElseThrow(() -> new RoomAccessException(RoomErrorCode.ANIME_NOT_SUPPORTED));
      OttProvider provider = command.provider();
      List<Episode> range =
          range(title, command.startCowatchEpisodeId(), command.endCowatchEpisodeId(), provider);
      Instant endsAt = startsAt.plusSeconds(runtimeSec(range, provider));

      Instant weekStart = ScheduleWeek.of(startsAt).start();
      if (slots.existsForMember(command.userId(), weekStart)) {
        throw new ScheduleException(ScheduleErrorCode.SLOT_LIMIT);
      }
      if (slots.overlaps(startsAt, endsAt)) {
        throw new ScheduleException(ScheduleErrorCode.SLOT_OVERLAP);
      }
      ScheduleSlotRow row =
          new ScheduleSlotRow(
              UuidV7.next(now),
              weekStart,
              startsAt,
              endsAt,
              command.cowatchTitleId(),
              command.startCowatchEpisodeId(),
              command.endCowatchEpisodeId(),
              command.userId(),
              null,
              null,
              provider);
      switch (slots.insert(row, now)) {
        case OVERLAP -> throw new ScheduleException(ScheduleErrorCode.SLOT_OVERLAP);
        case MEMBER_WEEK_TAKEN -> throw new ScheduleException(ScheduleErrorCode.SLOT_LIMIT);
        case INSERTED -> {
          result = "CREATED";
          slotId = row.id();
        }
      }
      return slot(row, Optional.of(title), resolve(Set.of(command.userId())), Status.SCHEDULED);
    } catch (YrisException e) {
      result = result == null ? e.errorCode().slug() : result;
      throw e;
    } catch (RuntimeException e) {
      result = result == null ? "error" : result;
      throw e;
    } finally {
      log.atInfo()
          .setMessage("schedule.slot.create")
          .addKeyValue("slotId", slotId)
          .addKeyValue("userId", command.userId())
          .addKeyValue("result", result)
          .log();
    }
  }

  /**
   * 회원이 자기 편성을 취소한다 — 행은 지우지 않고 취소 시각을 채운다. 편성 행을 잠그고 판정하므로 같은 편성의 봇 잇기({@link
   * ScheduleRoomLinker#link})와 겹쳐도 먼저 잠근 쪽만 이긴다: 취소가 이기면 잇기는 없는 편성(404), 잇기가 이기면 취소는 방이 이어진
   * 편성(409)이다.
   *
   * @throws ScheduleException {@code system-account-forbidden} · {@code
   *     schedule-slot-not-found}(UUID 꼴 아님·없음·이미 취소됨) · {@code slot-not-owner}(남의 편성·운영 편성) ·
   *     {@code slot-cancel-closed}(이어진 방이 있음(끝난 방 포함)·지금 ≥ 시작 − 취소 마감)
   */
  @Transactional
  public void cancel(CancelScheduleSlotCommand command) {
    String result = null;
    UUID slotId = null;
    try {
      if (command.usage().systemAccount()) {
        throw new ScheduleException(ScheduleErrorCode.SYSTEM_ACCOUNT_FORBIDDEN);
      }
      slotId =
          ScheduleRoomLinker.parseSlotId(command.slotId())
              .orElseThrow(() -> new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND));
      ScheduleSlotRow slot =
          slots
              .findForUpdate(slotId)
              .orElseThrow(() -> new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_NOT_FOUND))
              .slot();
      if (!command.userId().equals(slot.scheduledBy())) {
        throw new ScheduleException(ScheduleErrorCode.SLOT_NOT_OWNER);
      }
      // 시각은 잠근 뒤에 읽는다 — 잠금을 기다린 시간만큼 늦은 판정이 마감을 넘기지 않게.
      Instant now = clock.instant();
      if (slot.roomUid() != null
          || !now.isBefore(slot.startsAt().minus(properties.cancelClosesBefore()))) {
        throw new ScheduleException(ScheduleErrorCode.SLOT_CANCEL_CLOSED);
      }
      slots.cancel(slotId, now);
      result = "CANCELLED";
    } catch (YrisException e) {
      result = e.errorCode().slug();
      throw e;
    } catch (RuntimeException e) {
      result = "error";
      throw e;
    } finally {
      log.atInfo()
          .setMessage("schedule.slot.cancel")
          .addKeyValue("slotId", slotId)
          .addKeyValue("userId", command.userId())
          .addKeyValue("result", result)
          .log();
    }
  }

  /**
   * 시작 시각 — KST 30분 단위(:00·:30, 초·나노초 0), 이번 주 안, 지금부터 편성 마감({@code yris.schedule.min-lead})보다 넘게
   * 남은 시각. 끝 시각은 다음 주로 넘어가도 된다.
   *
   * <p>30분 단위는 KST로 센다. 지금 쓰는 시간대 오프셋이 시간 단위라 UTC로 세도 같지만, 규칙의 정본이 KST라 그대로 옮긴다.
   */
  private void requireStart(Instant startsAt, Instant now) {
    ZonedDateTime local = startsAt.atZone(ScheduleWeek.KST);
    boolean onHalfHour =
        local.getMinute() % 30 == 0 && local.getSecond() == 0 && local.getNano() == 0;
    boolean thisWeek = ScheduleWeek.of(now).contains(startsAt);
    boolean farEnough = Duration.between(now, startsAt).compareTo(properties.minLead()) > 0;
    if (!onHalfHour || !thisWeek || !farEnough) {
      throw new ScheduleException(ScheduleErrorCode.SLOT_START_INVALID);
    }
  }

  /**
   * 범위 안 회차를 (시즌, 화) 순으로 — 두 회차가 그 작품의 회차이고 시작 ≤ 끝이어야 하며(시즌을 걸쳐도 된다), 범위 안 회차가 모두 편성 OTT에 이어져 있어야
   * 한다(SD-23). 방 만들기와 달리 범위 전체의 링크를 본다 — 링크 없는 회차는 재생이 건너뛰어 끝 시각이 어긋난다.
   */
  private static List<Episode> range(
      SupportedTitle title, long start, long end, OttProvider provider) {
    List<Episode> line =
        title.seasons().stream()
            .sorted(Comparator.comparingInt(Season::number))
            .flatMap(s -> s.episodes().stream().sorted(Comparator.comparingInt(Episode::number)))
            .toList();
    int from = indexOf(line, start);
    int to = indexOf(line, end);
    if (from < 0 || to < 0 || from > to) {
      throw new RoomAccessException(RoomErrorCode.EPISODE_RANGE_INVALID);
    }
    List<Episode> range = line.subList(from, to + 1);
    if (!range.stream().allMatch(episode -> linked(episode, provider))) {
      throw new RoomAccessException(RoomErrorCode.EPISODE_RANGE_INVALID);
    }
    return range;
  }

  private static int indexOf(List<Episode> line, long cowatchEpisodeId) {
    for (int i = 0; i < line.size(); i++) {
      if (line.get(i).cowatchEpisodeId() == cowatchEpisodeId) {
        return i;
      }
    }
    return -1;
  }

  /** 편성 OTT로 재생할 수 있는 회차 — 동기화의 회차 줄 세우기와 같은 판정이다. */
  private static boolean linked(Episode episode, OttProvider provider) {
    return episode.link(provider).isPresent();
  }

  /** 편성 OTT 링크 길이(초, 링크 길이가 비면 회차 길이). 링크가 없거나 비면 null. */
  private static Integer linkRuntimeSec(Episode episode, OttProvider provider) {
    return episode.link(provider).map(EpisodeLink::runtimeSec).orElse(null);
  }

  /**
   * 범위 안 회차 러닝타임 합(초) — 편성 OTT 링크 길이(SD-16, 링크 길이가 비면 회차 길이), 없으면 TMDB 분 × 60. 하나라도 둘 다 없거나 합이 길이
   * 상한({@code yris.schedule.max-duration}, 3시간)을 넘으면 회차 범위 오류다.
   *
   * <p>TMDB 분은 작품 조회 계약에 없어서 링크 길이가 없는 회차만 회차 표에서 읽는다.
   */
  private long runtimeSec(List<Episode> range, OttProvider provider) {
    List<Long> withoutRuntime =
        range.stream()
            .filter(e -> !positive(linkRuntimeSec(e, provider)))
            .map(Episode::cowatchEpisodeId)
            .toList();
    Map<Long, Integer> tmdbMinutes =
        withoutRuntime.isEmpty() ? Map.of() : slots.tmdbRuntimeMinutes(withoutRuntime);
    long total = 0;
    for (Episode episode : range) {
      Integer linkRuntime = linkRuntimeSec(episode, provider);
      if (positive(linkRuntime)) {
        total += linkRuntime;
        continue;
      }
      Integer minutes = tmdbMinutes.get(episode.cowatchEpisodeId());
      if (!positive(minutes)) {
        throw new RoomAccessException(RoomErrorCode.EPISODE_RANGE_INVALID);
      }
      total += (long) minutes * SECONDS_PER_MINUTE;
    }
    if (total > properties.maxDuration().toSeconds()) {
      throw new RoomAccessException(RoomErrorCode.EPISODE_RANGE_INVALID);
    }
    return total;
  }

  private static boolean positive(Integer value) {
    return value != null && value > 0;
  }

  /**
   * 위에서부터 먼저 맞는 것 — 끝 시각이 지났거나 이어진 방이 마지막 화 완료로 끝났으면 끝, 이어진 방이 살아 있으면 시작 시각 전후로 열림·진행, 그 밖(이어진 방이
   * 없음·방 행을 찾지 못함·다른 이유로 끝남)은 예정이다.
   */
  static Status status(WeekSlot row, Instant now) {
    ScheduleSlotRow slot = row.slot();
    if (!now.isBefore(slot.endsAt()) || row.roomCompleted()) {
      return Status.ENDED;
    }
    if (row.roomStatus() == RoomStatus.LIVE) {
      return now.isBefore(slot.startsAt()) ? Status.OPEN : Status.LIVE;
    }
    return Status.SCHEDULED;
  }

  private ScheduleSlotResult slot(
      ScheduleSlotRow row,
      Optional<SupportedTitle> title,
      Map<UUID, DisplayName> names,
      Status status) {
    boolean roomOpen = status == Status.OPEN || status == Status.LIVE;
    return new ScheduleSlotResult(
        row.id(),
        row.startsAt(),
        row.endsAt(),
        anime(row.cowatchTitleId(), title),
        new EpisodeRange(
            ref(title, row.startCowatchEpisodeId()), ref(title, row.endCowatchEpisodeId())),
        scheduledBy(row.scheduledBy(), names),
        status,
        roomOpen ? RoomIds.of(row.roomUid()) : null,
        row.discordEventId(),
        row.provider());
  }

  /**
   * 방 응답과 같은 작품 칸 — 포스터는 CDN 절대 주소로 바꾸고, 배너가 없으면 목록용 주소로 대신한다. 방 도메인의 같은 규칙({@code
   * room.service.TitleEpisodes})은 패키지 밖에 열려 있지 않아 같은 규칙을 여기 옮겨 둔다.
   */
  private RoomAnime anime(long cowatchTitleId, Optional<SupportedTitle> title) {
    return title
        .map(
            t ->
                new RoomAnime(
                    cowatchTitleId,
                    t.animeId(),
                    t.title() == null ? UNKNOWN_TITLE : t.title(),
                    assets.absoluteUrl(t.coverAssetKey()),
                    assets.absoluteUrl(
                        t.bannerAssetKey() != null ? t.bannerAssetKey() : t.coverAssetKey())))
        .orElseGet(() -> new RoomAnime(cowatchTitleId, null, UNKNOWN_TITLE, null, null));
  }

  /** 회차 참조 — 작품에서 번호를 찾지 못하면 ID만 남긴다. 디스코드 이벤트 이름의 회차 범위도 이것으로 푼다. */
  public static EpisodeRef ref(Optional<SupportedTitle> title, long cowatchEpisodeId) {
    if (title.isPresent()) {
      for (Season season : title.get().seasons()) {
        for (Episode episode : season.episodes()) {
          if (episode.cowatchEpisodeId() == cowatchEpisodeId) {
            return new EpisodeRef(cowatchEpisodeId, season.number(), episode.number());
          }
        }
      }
    }
    return new EpisodeRef(cowatchEpisodeId, null, null);
  }

  /** 운영 편성이면 null, 회원이면 uid와 닉네임 — 닉네임을 풀지 못하면 닉네임 두 칸만 null이고 uid는 늘 싣는다. */
  private static ScheduledBy scheduledBy(UUID member, Map<UUID, DisplayName> names) {
    if (member == null) {
      return null;
    }
    DisplayName name = names.get(member);
    return new ScheduledBy(
        member, name == null ? null : name.nickname(), name == null ? null : name.nicknameCode());
  }

  private Map<UUID, DisplayName> resolve(Set<UUID> members) {
    if (members.isEmpty()) {
      return Map.of();
    }
    try {
      return Objects.requireNonNullElse(displayNames.resolve(members), Map.of());
    } catch (RuntimeException e) {
      log.warn("schedule nicknames unavailable — responding without them cause={}", e.toString());
      return Map.of();
    }
  }
}
