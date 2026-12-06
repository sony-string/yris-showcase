package com.yris.core.animelike.service;

import com.yris.core.animelike.repository.AnimeLikeRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 좋아요 수 하루 스냅숏 — 어뷰징을 되돌린 뒤 결과를 비교하는 기준이다(SD-5 · FR-10). 14일 지난 줄은 지운다.
 *
 * <p>(날짜, 작품)이 기본 키라 같은 날 두 번 돌아도 한 벌이다 — 멱등이라 잠금이 없다({@code SchedulingConfig} 방침).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnimeLikeSnapshotJob {

  private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
  private static final int RETENTION_DAYS = 14;

  private final AnimeLikeRepository animeLikeRepository;
  private final Clock clock;

  @Scheduled(cron = "${yris.anime-like.snapshot.cron:0 20 4 * * *}", zone = "Asia/Seoul")
  @Transactional(transactionManager = "transactionManager")
  public void takeSnapshot() {
    LocalDate today = LocalDate.now(clock.withZone(KOREA));
    animeLikeRepository.insertDailySnapshot(today);
    int purged = animeLikeRepository.deleteDailySnapshotsBefore(today.minusDays(RETENTION_DAYS));
    log.info("좋아요 하루 스냅숏 — {} · 지난 줄 {}줄 삭제", today, purged);
  }
}
