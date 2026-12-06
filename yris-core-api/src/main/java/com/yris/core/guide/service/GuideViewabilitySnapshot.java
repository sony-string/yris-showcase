package com.yris.core.guide.service;

import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideViewRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * 가이드 열람 가능 여부 판정 사본 — 공개 작품 전부의 판정 결과를 서버 메모리에 들고, 요청은 이 사본만 읽는다.
 *
 * <p>판정 값은 어드민이 가이드를 게시하거나 회차 공개를 바꿀 때만 바뀌는데, 목록 화면은 요청마다 그 값을 저장소에 묻고 300ms만 기다렸다. 새 서버가 뜬 직후에는
 * 연결과 조회 길이 덜 데워져 그 상한을 넘기기 일쑤였다. 사본은 저장소를 요청이 아니라 주기 작업에서만 부르고, 서버가 요청을 받기 전에 한 번 채운다 — 요청 경로에서
 * 저장소 대기가 사라진다.
 *
 * <p>갱신은 사본을 통째로 바꿔 끼운다. 갱신이 실패하면 직전 사본을 계속 쓰고 실패를 센다. 저장소가 일부 작품을 답하지 못하면 그 작품만 직전 값을 남긴다. 어드민 변경은
 * 갱신 간격(기본 1분)만큼 늦게 보이고, 그동안은 서버마다 사본이 잠깐 다를 수 있다.
 *
 * <p>기동 때 채우기는 연결 예열({@link GuideStoreWarmup}) 뒤에, 더 긴 상한으로 몇 번까지 시도한다. 그래도 한 번도 채우지 못했으면 판정은 사본이
 * 채워질 때까지 요청마다 저장소에 묻는 길로 돈다 — 빈 사본으로 전 작품을 «모름»으로 내보내지 않고, 그 길의 판정 실패 신호도 그대로 남는다.
 *
 * <p>주기 갱신은 이 사본 전용 스레드에서 돈다. 공용 예약 스레드(연결 유지·순위 스냅숏·파기 잡)를 쓰면 DB가 응답하지 않을 때 갱신이 그 스레드를 붙잡아 연결 유지까지
 * 멈춘다. 전용 스레드가 묶이면 사본만 굳고, 그건 사본 나이 지표가 드러낸다.
 *
 * <p>설정({@code yris.guide-viewability.snapshot.enabled})을 끄면 아무것도 하지 않고, 판정은 요청마다 저장소에 묻는 길로 돌아간다 —
 * 로컬과 테스트는 그 길을 쓰고, 운영에서도 사본에 문제가 생기면 코드 배포 없이 환경 변수로 되돌릴 수 있다.
 */
@Slf4j
@Service
@Order(GuideStoreWarmup.ORDER + 1)
class GuideViewabilitySnapshot implements ApplicationRunner {

  /** 사본을 마지막으로 갱신한 뒤 흐른 초. 갱신이 멈추면 오른다. */
  static final String AGE_GAUGE = "yris.guide.viewability.snapshot.age";

  /** 사본 갱신 실패. 태그 {@code reason}은 {@code dynamodb}·{@code timeout}·{@code database}다. */
  static final String REFRESH_FAILED = "yris.guide.viewability.snapshot.refresh.failed";

  /** 저장소가 일부 작품을 답하지 못해 그 작품의 직전 값을 남긴 갱신. */
  static final String REFRESH_PARTIAL = "yris.guide.viewability.snapshot.refresh.partial";

  /** BatchGetItem 한 콜의 키 한도 — 저장소 제약이다. 사본은 작품 수가 이를 넘으면 나눠 부른다. */
  static final int BATCH_KEY_LIMIT = 100;

  /** 기동 때 채우기 시도 횟수 — 새 서버의 첫 저장소 호출은 몇 초가 걸릴 수 있다. */
  static final int STARTUP_ATTEMPTS = 3;

  private final GuideViewRepository viewRepository;
  private final GuideCatalogRepository catalogRepository;
  private final GuideViewabilityJudge judge;
  private final MeterRegistry meterRegistry;
  private final Clock clock;
  private final boolean enabled;

  /** 갱신이 저장소를 기다리는 상한 — 요청이 기다리는 것이 아니라서 판정 상한(300ms)보다 넉넉히 둔다. */
  private final Duration waitLimit;

  /** 기동 때 채우기의 상한 — 첫 호출이 자격 증명·TLS·SDK 첫 실행을 떠안으므로 주기 갱신보다 길게 둔다. */
  private final Duration startupWaitLimit;

  private final Duration interval;
  private final Instant createdAt;
  private ScheduledExecutorService refresher;

  private volatile Map<Long, Boolean> viewable = Map.of();
  private volatile Instant refreshedAt;

  GuideViewabilitySnapshot(
      GuideViewRepository viewRepository,
      GuideCatalogRepository catalogRepository,
      GuideViewabilityJudge judge,
      MeterRegistry meterRegistry,
      Clock clock,
      @Value("${yris.guide-viewability.snapshot.enabled:false}") boolean enabled,
      @Value("${yris.guide-viewability.snapshot.wait-limit:PT5S}") Duration waitLimit,
      @Value("${yris.guide-viewability.snapshot.startup-wait-limit:PT10S}")
          Duration startupWaitLimit,
      @Value("${yris.guide-viewability.snapshot.interval:PT1M}") Duration interval) {
    this.viewRepository = viewRepository;
    this.catalogRepository = catalogRepository;
    this.judge = judge;
    this.meterRegistry = meterRegistry;
    this.clock = clock;
    this.enabled = enabled;
    this.waitLimit = waitLimit;
    this.startupWaitLimit = startupWaitLimit;
    this.interval = interval;
    this.createdAt = clock.instant();
    if (enabled) {
      Gauge.builder(AGE_GAUGE, this, GuideViewabilitySnapshot::ageSeconds)
          .baseUnit("seconds")
          .register(meterRegistry);
    }
  }

  boolean isEnabled() {
    return enabled;
  }

  /** 한 번이라도 채웠는가 — 아니면 판정은 요청마다 저장소에 묻는 길로 돈다. */
  boolean isFilled() {
    return refreshedAt != null;
  }

  /**
   * 기동 때 채우고 주기 갱신을 시작한다 — 러너가 끝나야 준비 상태가 「요청 받음」으로 바뀌므로, 첫 요청부터 사본을 읽는다. 채우지 못해도 기동은 계속하고, 주기 갱신이
   * 다시 채운다.
   */
  @Override
  public void run(ApplicationArguments args) {
    if (!enabled) {
      return;
    }
    for (int attempt = 1; attempt <= STARTUP_ATTEMPTS && !refresh(startupWaitLimit); attempt++) {
      log.warn("가이드 열람 가능 여부 사본을 기동 때 채우지 못했습니다: attempt={}", attempt);
    }
    refresher =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("viewability-snapshot").daemon().factory());
    refresher.scheduleWithFixedDelay(
        this::refresh, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
  }

  @PreDestroy
  void stop() {
    if (refresher != null) {
      refresher.shutdownNow();
    }
  }

  /** 요청한 작품 중 사본에 있는 작품만 돌려준다 — 없는 작품(사본이 아직 비었거나 그 뒤에 공개된 작품)은 호출부가 «모름»으로 다룬다. */
  Map<Long, Boolean> find(List<Long> animeIds) {
    Map<Long, Boolean> current = viewable;
    Map<Long, Boolean> found = new HashMap<>();
    for (Long animeId : animeIds) {
      Boolean value = current.get(animeId);
      if (value != null) {
        found.put(animeId, value);
      }
    }
    return found;
  }

  /** 주기 갱신 한 차례 — 실패는 세고 삼킨다(전용 스레드의 예약이 끊기지 않게). */
  void refresh() {
    refresh(waitLimit);
  }

  /** 사본을 새로 만들어 바꿔 끼운다. 실패하면 직전 사본을 두고 {@code false}다. */
  synchronized boolean refresh(Duration limit) {
    List<Long> animeIds;
    Map<Long, Optional<Integer>> ceilings = new HashMap<>();
    try {
      animeIds = catalogRepository.findOpenedAnimeIds();
      for (int from = 0; from < animeIds.size(); from += BATCH_KEY_LIMIT) {
        List<Long> batch =
            animeIds.subList(from, Math.min(from + BATCH_KEY_LIMIT, animeIds.size()));
        ceilings.putAll(
            viewRepository
                .findPublishedCeilings(batch)
                .orTimeout(limit.toMillis(), TimeUnit.MILLISECONDS)
                .join());
      }
    } catch (RuntimeException failed) {
      fail(lookupReason(failed), failed);
      return false;
    }

    Map<Long, Boolean> judged;
    try {
      judged = judge.judge(ceilings);
    } catch (RuntimeException failed) {
      fail("database", failed);
      return false;
    }

    Map<Long, Boolean> previous = viewable;
    Map<Long, Boolean> next = new HashMap<>(judged);
    int unanswered = 0;
    for (Long animeId : animeIds) {
      if (!ceilings.containsKey(animeId)) {
        unanswered++;
        Boolean kept = previous.get(animeId);
        if (kept != null) {
          next.put(animeId, kept);
        }
      }
    }
    if (unanswered > 0) {
      log.warn(
          "가이드 열람 가능 여부 사본을 갱신하며 저장소가 일부 작품을 답하지 못했습니다 — 그 작품은 직전 값을 씁니다: requested={}, unanswered={}",
          animeIds.size(),
          unanswered);
      Counter.builder(REFRESH_PARTIAL).register(meterRegistry).increment();
    }
    viewable = Map.copyOf(next);
    refreshedAt = clock.instant();
    return true;
  }

  private void fail(String reason, Throwable cause) {
    log.warn(
        "가이드 열람 가능 여부 사본을 갱신하지 못했습니다 — 직전 사본을 계속 씁니다: reason={}, refreshedAt={}",
        reason,
        refreshedAt,
        cause);
    Counter.builder(REFRESH_FAILED).tag("reason", reason).register(meterRegistry).increment();
  }

  /** 상한 초과는 {@code timeout}, 저장소 실패는 {@code dynamodb}, 그 밖(PG 조회 등)은 {@code database}다. */
  private static String lookupReason(RuntimeException failed) {
    if (failed.getCause() instanceof TimeoutException) {
      return "timeout";
    }
    return failed instanceof DataAccessException ? "database" : "dynamodb";
  }

  private double ageSeconds() {
    Instant since = refreshedAt == null ? createdAt : refreshedAt;
    return Duration.between(since, clock.instant()).toMillis() / 1000.0;
  }
}
