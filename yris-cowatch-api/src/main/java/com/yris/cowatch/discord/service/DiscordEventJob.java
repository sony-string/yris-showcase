package com.yris.cowatch.discord.service;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.discord.repository.DiscordRedisRepository;
import com.yris.cowatch.schedule.dto.interdomain.result.DiscordCancelledSlotResult;
import com.yris.cowatch.schedule.dto.interdomain.result.DiscordSlotResult;
import com.yris.cowatch.schedule.service.ScheduleDiscordEvents;
import com.yris.cowatch.schedule.service.ScheduleService;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Service;

/**
 * 디스코드 편성 이벤트 맞추기(SPEC-FDH-404) — 1분마다 잠금을 잡은 인스턴스 하나가 편성 표와 디스코드 서버 이벤트를 맞춘다. 편성은 cowatch-api(회원)와
 * admin-api(운영)가 표에 직접 넣고 취소하므로 편성 API 경로가 아니라 표를 읽어 맞춘다.
 *
 * <p>회차: 설정 행 읽기 → 취소됐고 이벤트가 남은 편성의 이벤트 지우기(스위치와 관계없이) → 스위치가 켜져 있으면 시작이 지금 + 1분보다 뒤이고 이벤트가 없는 편성을
 * 시작 순으로 만들기. 지우기를 먼저 한다 — 한도·권한 실패로 회차가 멈춰도 취소된 편성의 알림이 남는 쪽을 줄이고, 서버당 이벤트 100개 자리도 먼저 비운다. 디스코드
 * 호출은 트랜잭션 밖이고 이벤트 ID 적기·비우기는 행마다 UPDATE 한 문장이다. 작품을 찾지 못한 편성은 건너뛰고 다음 회차에 다시 본다.
 *
 * <p>실패: 설정 행을 읽지 못하면 그 회차를 건너뛴다(WARN). 디스코드가 429·401·403이면 회차의 남은 일을 멈추고, 그 밖의 실패는 그 편성만 WARN
 * {@code cowatch.discord.event.failed}를 남기고 다음 편성으로 간다. 이벤트를 만들고 ID를 적지 못하면 ERROR를 남기고 회차를 멈춘다 — 다음
 * 회차에 같은 편성의 이벤트가 하나 더 생기므로 사람이 디스코드에서 지운다.
 *
 * <p>로비 대조({@code LobbyReconciler})와 같은 틀이다 — 공용 스케줄러가 아니라 이 빈이 가진 스레드 하나에서 돌고, 성공한 회차는 잠금을 풀지
 * 않아(수명 = 주기) 클러스터 전체에서 주기마다 한 번이 되며, 실패한 회차만 풀어 다음 인스턴스가 곧바로 잇는다. 봇 토큰이나 서버 ID가 비면(로컬·테스트) 뜨지 않는다.
 * 로그는 만들거나 지운 이벤트가 있을 때만 INFO {@code discord.events} 한 줄이다.
 */
@Slf4j
@Service
public class DiscordEventJob implements SmartLifecycle {

  /** 끄는 단계 — 웹 서버 정지 뒤, Redis·DB 연결을 끄기 전. */
  static final int PHASE = WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE - 1024;

  /** 멈출 때 도는 회차가 끝나기를 기다리는 한도. 못 끝낸 일은 다음 기동의 회차가 한다. */
  static final Duration STOP_GRACE = Duration.ofSeconds(2);

  /** 시작까지 이보다 적게 남은 편성은 이벤트를 만들지 않는다. */
  static final Duration MIN_LEAD = Duration.ofMinutes(1);

  private final DiscordSettings settings;
  private final ScheduleDiscordEvents slots;
  private final CatalogClient catalog;
  private final DiscordEventClient discord;
  private final DiscordRedisRepository lock;
  private final DiscordProperties properties;
  private final Clock clock;

  private volatile ScheduledExecutorService scheduler;
  private volatile boolean running;

  public DiscordEventJob(
      DiscordSettings settings,
      ScheduleDiscordEvents slots,
      CatalogClient catalog,
      DiscordEventClient discord,
      DiscordRedisRepository lock,
      DiscordProperties properties,
      Clock clock) {
    this.settings = settings;
    this.slots = slots;
    this.catalog = catalog;
    this.discord = discord;
    this.lock = lock;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * 회차 하나 — 잠금을 잡지 못하면 아무것도 하지 않는다.
   *
   * @return 잠금을 잡아 회차를 돌았으면 true
   */
  public boolean runOnce() {
    String token = UUID.randomUUID().toString();
    try {
      if (!lock.tryLock(token, properties.lockTtl())) {
        log.debug("discord events skipped — another instance holds the lock");
        return false;
      }
    } catch (RuntimeException e) {
      log.error("discord events failed — lock unavailable, retrying next round", e);
      return false;
    }
    long started = System.nanoTime();
    Tally tally = new Tally();
    try {
      run(tally);
    } catch (InterruptedException e) {
      // 멈추는 중이다 — 남은 일은 다른 인스턴스가 곧바로 잇게 잠금을 푼다.
      tally.failed = true;
      Thread.currentThread().interrupt();
    } catch (RuntimeException e) {
      tally.failed = true;
      log.error("discord events failed — retrying next round", e);
    }
    if (tally.failed) {
      release(token);
    }
    if (tally.created > 0 || tally.deleted > 0) {
      log.atInfo()
          .setMessage("discord.events")
          .addKeyValue("created", tally.created)
          .addKeyValue("deleted", tally.deleted)
          .addKeyValue("failedSlots", tally.failedSlots)
          .addKeyValue("tookMs", Duration.ofNanos(System.nanoTime() - started).toMillis())
          .log();
    }
    return true;
  }

  private void run(Tally tally) throws InterruptedException {
    boolean enabled;
    try {
      enabled = settings.eventsEnabled();
    } catch (RuntimeException e) {
      tally.failed = true;
      log.warn("discord events skipped — settings read failed cause={}", e.toString());
      return;
    }
    for (DiscordCancelledSlotResult slot : slots.cancelledWithEvent()) {
      if (!delete(tally, slot)) {
        return;
      }
    }
    if (!enabled) {
      return;
    }
    Map<Long, Optional<SupportedTitle>> titles = new HashMap<>();
    for (DiscordSlotResult slot : slots.withoutEvent(clock.instant().plus(MIN_LEAD))) {
      Optional<SupportedTitle> title =
          titles.computeIfAbsent(slot.cowatchTitleId(), catalog::findSupportedTitle);
      if (title.isPresent() && !create(tally, slot, title.get())) {
        return;
      }
    }
  }

  /**
   * @return 회차를 이어 가는지
   */
  private boolean delete(Tally tally, DiscordCancelledSlotResult slot) throws InterruptedException {
    try {
      discord.delete(slot.discordEventId());
    } catch (DiscordCallException e) {
      tally.failedSlots++;
      failed("delete", slot.slotId(), e);
      return !e.stopsRound();
    }
    slots.clearEvent(slot.slotId(), slot.discordEventId());
    tally.deleted++;
    return true;
  }

  /**
   * @return 회차를 이어 가는지
   */
  private boolean create(Tally tally, DiscordSlotResult slot, SupportedTitle title)
      throws InterruptedException {
    Optional<SupportedTitle> found = Optional.of(title);
    String name =
        DiscordEventClient.name(
            title.title(),
            ScheduleService.ref(found, slot.startCowatchEpisodeId()),
            ScheduleService.ref(found, slot.endCowatchEpisodeId()),
            slot.provider());
    String eventId;
    try {
      eventId = discord.create(name, slot.startsAt(), slot.endsAt());
    } catch (DiscordCallException e) {
      tally.failedSlots++;
      failed("create", slot.slotId(), e);
      return !e.stopsRound();
    }
    try {
      if (slots.recordEvent(slot.slotId(), eventId)) {
        tally.created++;
        return true;
      }
      log.error(
          "discord event created but not recorded — slot already has an event, delete the duplicate"
              + " on Discord slotId={} eventId={}",
          slot.slotId(),
          eventId);
      return true;
    } catch (RuntimeException e) {
      tally.failed = true;
      log.error(
          "discord event created but not recorded — next round creates a duplicate, delete it on"
              + " Discord slotId={} eventId={}",
          slot.slotId(),
          eventId,
          e);
      return false;
    }
  }

  private static void failed(String action, UUID slotId, DiscordCallException e) {
    log.atWarn()
        .addKeyValue("event", "cowatch.discord.event.failed")
        .addKeyValue("action", action)
        .addKeyValue("slotId", slotId)
        .addKeyValue("status", e.status())
        .addKeyValue("cause", e.getMessage())
        .log("cowatch discord event failed");
  }

  /** 잠금을 푼다 — 풀지 못해도 수명(TTL)이 지나면 풀린다. */
  private void release(String token) {
    try {
      lock.releaseLock(token);
    } catch (RuntimeException e) {
      log.warn("discord events lock not released — expires by itself cause={}", e.toString());
    }
  }

  /** 주기 작업 — 무엇이 새든 스케줄러가 뒤 회차를 조용히 멈추지 않게 여기서 잡아 남긴다. */
  private void runSafely() {
    try {
      runOnce();
    } catch (Throwable e) {
      log.error("discord events failed — retrying next round", e);
      if (e instanceof VirtualMachineError fatal) {
        throw fatal;
      }
    }
  }

  @Override
  public void start() {
    running = true;
    if (!properties.configured()) {
      log.info("discord events off — bot token or guild id is empty");
      return;
    }
    ScheduledExecutorService created =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("discord-events").daemon().factory());
    created.scheduleWithFixedDelay(
        this::runSafely,
        properties.interval().toMillis(),
        properties.interval().toMillis(),
        TimeUnit.MILLISECONDS);
    scheduler = created;
  }

  @Override
  public void stop() {
    running = false;
    ScheduledExecutorService current = scheduler;
    scheduler = null;
    if (current == null) {
      return;
    }
    current.shutdown();
    try {
      if (!current.awaitTermination(STOP_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
        current.shutdownNow();
      }
    } catch (InterruptedException e) {
      current.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  @Override
  public int getPhase() {
    return PHASE;
  }

  /** 한 회차에 한 일의 수. */
  private static final class Tally {
    private int created;
    private int deleted;
    private int failedSlots;
    private boolean failed;
  }
}
