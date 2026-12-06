package com.yris.admin.member.service;

import com.yris.admin.audit.service.AuditLogWriter;
import java.time.Clock;
import java.time.Instant;
import java.time.Period;
import java.time.ZoneOffset;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 운영팀 접속 기록 파기 — 대상 종류 {@code users}이고 기록일부터 2년 지난 행만 지운다(LD-4 · SPEC §3.7).
 *
 * <p>다른 대상 종류의 기록과 회원 표는 건드리지 않는다. 보관 규칙이 있는 것은 회원 열람·변경 기록뿐이다.
 *
 * <p>날짜는 달력으로 뺀다 — 2년을 고정 일수로 환산하면 윤년마다 하루씩 어긋난다. 기준일이 2월 29일이면 2년 전 2월 28일이 된다(core {@code
 * VisitorEmailPurgeJob}과 같은 모양).
 *
 * <p>분산 잠금이 없다. 태스크마다 돌아도 이미 지운 행은 다시 걸리지 않아 결과가 같다.
 */
@Service
public class MemberAccessLogPurgeJob {

  /** 보관 기간 — 처리방침 제5항 가목 (5)의 운영팀 접속 기록 2년. */
  static final Period RETENTION = Period.ofYears(2);

  private static final Logger LOG = LoggerFactory.getLogger(MemberAccessLogPurgeJob.class);

  private final AuditLogWriter auditLogWriter;
  private final Clock clock;

  public MemberAccessLogPurgeJob(AuditLogWriter auditLogWriter, Clock clock) {
    this.auditLogWriter = auditLogWriter;
    this.clock = clock;
  }

  /** 매일 04:30(KST). 테스트는 cron 을 {@code -}로 끄고 이 메서드를 직접 부른다. */
  @Scheduled(cron = "${yris.member.access-log.purge.cron}", zone = "Asia/Seoul")
  public int purgeExpiredAccessLogs() {
    Instant threshold = clock.instant().atZone(ZoneOffset.UTC).minus(RETENTION).toInstant();
    int purged = auditLogWriter.deleteBefore(MemberAuditActions.TARGET_TYPE, threshold);
    LOG.info("운영팀 접속 기록 파기 — {}건 삭제(기준 {})", purged, threshold);
    return purged;
  }
}
