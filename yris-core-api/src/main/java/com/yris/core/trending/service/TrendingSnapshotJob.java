package com.yris.core.trending.service;

import com.yris.core.anime.service.AnimeListService;
import com.yris.core.trending.repository.GuideViewTallyRepository;
import com.yris.core.trending.repository.GuideViewTallyRepository.ViewCount;
import com.yris.core.trending.repository.TrendingSnapshotRepository;
import com.yris.core.trending.repository.TrendingSnapshotRepository.SnapshotRow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 지금 많이 보는 가이드 순위 계산 — 5분마다, 그리고 서버가 뜰 때 한 번(SPEC-FDH-401 §4).
 *
 * <p>잠금이 없다. 칸 시각을 5분 단위로 내리고 (칸, 순위)가 기본 키라, 여러 서버가 같은 칸을 계산해도 먼저 쓴 한 벌만 남는다(NFR-3). 이미 그 칸이 있으면
 * 계산부터 건너뛴다.
 *
 * <p>대상은 작품 목록에 나오는 작품뿐이다 — 목록과 같은 게시 판정({@link AnimeListService#findPublishedAnimeIds})을 그대로 쓴다.
 */
@Slf4j
@Service
public class TrendingSnapshotJob {

  static final int SIZE = 10;

  private static final long SLOT_SECONDS = Duration.ofMinutes(5).toSeconds();
  private static final Duration RECENT = Duration.ofHours(24);
  private static final Duration FILLER = Duration.ofDays(7);

  private final GuideViewTallyRepository guideViewTallyRepository;
  private final TrendingSnapshotRepository trendingSnapshotRepository;
  private final AnimeListService animeListService;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public TrendingSnapshotJob(
      GuideViewTallyRepository guideViewTallyRepository,
      TrendingSnapshotRepository trendingSnapshotRepository,
      AnimeListService animeListService,
      @Qualifier("transactionManager") PlatformTransactionManager transactionManager,
      Clock clock) {
    this.guideViewTallyRepository = guideViewTallyRepository;
    this.trendingSnapshotRepository = trendingSnapshotRepository;
    this.animeListService = animeListService;
    this.transaction = new TransactionTemplate(transactionManager);
    this.clock = clock;
  }

  /** 배포 직후 5분 동안 순위가 비지 않게 한다. 실패해도 서버 기동을 막지 않는다 — 다음 5분 칸이 다시 계산한다. */
  @EventListener(ApplicationReadyEvent.class)
  public void takeSnapshotOnStartup() {
    try {
      takeSnapshot();
    } catch (RuntimeException e) {
      log.warn("기동 때 순위 계산 실패 — 다음 칸에서 다시 계산한다", e);
    }
  }

  @Scheduled(cron = "${yris.trending.snapshot.cron:0 */5 * * * *}", zone = "Asia/Seoul")
  public void takeSnapshot() {
    takeSnapshot(clock.instant());
  }

  /**
   * {@code now} 기준으로 한 칸을 계산한다. 24시간 조회로 10개가 안 차면 7일 조회 순으로 채운다. 대상 작품이 하나도 없으면 아무것도 남기지 않는다.
   *
   * @param now 계산 시각 — 스케줄은 서버 시각을, 테스트는 정한 시각을 넘긴다
   */
  public void takeSnapshot(Instant now) {
    Instant takenAt =
        Instant.ofEpochSecond(Math.floorDiv(now.getEpochSecond(), SLOT_SECONDS) * SLOT_SECONDS);
    if (trendingSnapshotRepository.exists(takenAt)) {
      return;
    }
    Set<Long> listed = new HashSet<>(animeListService.findPublishedAnimeIds().animeIds());
    List<SnapshotRow> rows = new ArrayList<>();
    append(rows, guideViewTallyRepository.countViewsAfter(now.minus(RECENT)), listed, false);
    if (rows.size() < SIZE) {
      append(rows, guideViewTallyRepository.countViewsAfter(now.minus(FILLER)), listed, true);
    }
    if (rows.isEmpty()) {
      return;
    }
    transaction.executeWithoutResult(status -> trendingSnapshotRepository.insertAll(takenAt, rows));
    log.info("순위 스냅숏 — {}개(기준 {})", rows.size(), takenAt);
  }

  /** 조회 수 순서 그대로 목록 작품만, 아직 없는 작품만, 10개까지 붙인다. */
  private static void append(
      List<SnapshotRow> rows, List<ViewCount> counts, Set<Long> listed, boolean filler) {
    Set<Long> taken = new HashSet<>(rows.stream().map(SnapshotRow::animeId).toList());
    for (ViewCount count : counts) {
      if (rows.size() >= SIZE) {
        return;
      }
      if (listed.contains(count.animeId()) && taken.add(count.animeId())) {
        rows.add(new SnapshotRow(rows.size() + 1, count.animeId(), count.viewCount(), filler));
      }
    }
  }
}
