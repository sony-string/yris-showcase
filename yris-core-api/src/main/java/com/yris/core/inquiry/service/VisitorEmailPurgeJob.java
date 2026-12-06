package com.yris.core.inquiry.service;

import com.yris.core.inquiry.repository.VisitorEmailRepository;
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
 * 비회원 회신 이메일 파기 — 보관 기간이 지난 주소만 지운다.
 *
 * <p>문의 행은 건드리지 않는다. 지우는 것은 연락처이고 문의 본문·처리 이력은 보존 대상이라, 파기 뒤에도 그 문의가 어떤 요청이었는지는 남는다.
 *
 * <p>기산은 접수 시각이다 — 비회원은 특정할 수 없어 「마지막 활동」 같은 기준을 만들 수 없다.
 *
 * <p>날짜 계산을 달력으로 하는 이유: 3년을 고정 일수로 환산하면 윤년마다 하루씩 어긋난다.
 */
@Slf4j
@Service
public class VisitorEmailPurgeJob {

  private final VisitorEmailRepository visitorEmailRepository;
  private final Clock clock;

  /**
   * 보관 기간 — 접수일로부터 3년. 화면 고지 문구와 같은 값이다.
   *
   * <p>상수가 아니라 설정인 이유: 어드민 서버가 같은 값을 자기 설정({@code yris.inquiry.visitor-email-retention})으로 들고 제출자
   * 카드의 「보관」 줄을 쓴다. 한쪽이 상수면 기간을 바꿀 때 두 서버가 서로 다른 말을 하는 상태를 거쳐야 한다.
   */
  private final Period retention;

  public VisitorEmailPurgeJob(
      VisitorEmailRepository visitorEmailRepository,
      Clock clock,
      @Value("${yris.inquiry.visitor-email-retention:P3Y}") Period retention) {
    this.visitorEmailRepository = visitorEmailRepository;
    this.clock = clock;
    this.retention = retention;
  }

  @Scheduled(cron = "${yris.inquiry.purge.cron}", zone = "Asia/Seoul")
  @Transactional(transactionManager = "transactionManager")
  public void purgeExpiredVisitorEmails() {
    Instant threshold = clock.instant().atZone(ZoneOffset.UTC).minus(retention).toInstant();
    int purged = visitorEmailRepository.deleteCreatedBefore(threshold);
    log.info("비회원 회신 이메일 파기 — {}건 삭제(기준 {})", purged, threshold);
  }
}
