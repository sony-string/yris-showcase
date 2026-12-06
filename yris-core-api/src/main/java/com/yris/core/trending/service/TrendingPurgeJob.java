package com.yris.core.trending.service;

import com.yris.core.trending.repository.GuideViewTallyRepository;
import com.yris.core.trending.repository.TrendingSnapshotRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 조회 집계·순위 스냅숏 정리 — 8일 지난 줄을 지운다. 되돌리기(어뷰징)에 필요한 기간만 남긴다(FR-10).
 *
 * <p>멱등이라 잠금이 없다({@code SchedulingConfig} 방침). 두 표 사이에 지킬 불변식이 없어 트랜잭션으로 묶지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrendingPurgeJob {

  private static final Duration RETENTION = Duration.ofDays(8);

  private final GuideViewTallyRepository guideViewTallyRepository;
  private final TrendingSnapshotRepository trendingSnapshotRepository;
  private final Clock clock;

  @Scheduled(cron = "${yris.trending.purge.cron:0 10 4 * * *}", zone = "Asia/Seoul")
  public void purge() {
    Instant threshold = clock.instant().minus(RETENTION);
    int tallies = guideViewTallyRepository.deleteBefore(threshold);
    int snapshots = trendingSnapshotRepository.deleteBefore(threshold);
    log.info("조회 집계·순위 스냅숏 정리 — 집계 {}줄 · 스냅숏 {}줄 삭제(기준 {})", tallies, snapshots, threshold);
  }
}
