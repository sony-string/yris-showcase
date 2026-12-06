package com.yris.core.guiderequest.service;

import com.yris.core.guiderequest.repository.GuideRequestRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비회원 가이드 요청 파기 — 요청일부터 보존 기간이 지난 행만 지운다.
 *
 * <p>기산은 요청 시각이다. 방문자 번호는 사람을 특정하지 않으므로 「마지막 활동」 같은 기준을 만들 수 없다. 회원 행은 계정 수명을 따르므로(계정 물리 삭제 때 FK 로
 * 함께 사라진다) 이 잡의 대상이 아니다.
 */
@Slf4j
@Service
public class GuideRequestPurgeJob {

  private final GuideRequestRepository guideRequestRepository;
  private final Clock clock;

  /** 보존 기간 — 기본 1년(달력 기준). 운영 값이라 설정에 둔다. */
  private final Period retention;

  public GuideRequestPurgeJob(
      GuideRequestRepository guideRequestRepository,
      Clock clock,
      @Value("${yris.guide-request.visitor-retention:P1Y}") Period retention) {
    this.guideRequestRepository = guideRequestRepository;
    this.clock = clock;
    this.retention = retention;
  }

  @Scheduled(cron = "${yris.guide-request.purge.cron}", zone = "Asia/Seoul")
  @Transactional(transactionManager = "transactionManager")
  public void purgeExpiredVisitorRequests() {
    Instant threshold = clock.instant().atZone(ZoneOffset.UTC).minus(retention).toInstant();
    int purged = guideRequestRepository.deleteVisitorRequestsCreatedBefore(threshold);
    log.info("비회원 가이드 요청 파기 — {}건 삭제(기준 {})", purged, threshold);
  }
}
