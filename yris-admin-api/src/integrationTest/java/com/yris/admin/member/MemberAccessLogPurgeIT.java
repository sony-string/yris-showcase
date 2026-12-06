package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.member.service.MemberAccessLogPurgeJob;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 운영팀 접속 기록 2년 파기(LD-4 · SPEC §3.7, 케이스 60~62) — cron 은 테스트에서 꺼져 있고 메서드를 직접 부른다.
 *
 * <p>기준은 고정 시계 {@link #NOW}에서 UTC 달력으로 2년 뺀 시각이다. 경계 1초 안팎의 행으로 «이른 것만 지운다»를 본다.
 */
class MemberAccessLogPurgeIT extends MemberIntegrationTest {

  private static final Instant THRESHOLD = NOW.atZone(ZoneOffset.UTC).minusYears(2).toInstant();

  @Autowired MemberAccessLogPurgeJob purgeJob;

  @Test
  @DisplayName("케이스 60 — 2년 1초 전 users 행 둘만 지워지고 1일 전 행·cowatch_title 3년 전 행은 남는다")
  void purgesOnlyExpiredMemberRows() {
    seedRows();

    int purged = purgeJob.purgeExpiredAccessLogs();

    assertThat(purged).isEqualTo(2);
    assertThat(remainingLabels()).containsExactly("recent-view", "recent-change", "cowatch-old");
  }

  @Test
  @DisplayName("케이스 61 — 다시 돌리면 지운 건수 0, 남은 행 그대로")
  void isIdempotent() {
    seedRows();
    purgeJob.purgeExpiredAccessLogs();

    assertThat(purgeJob.purgeExpiredAccessLogs()).isZero();
    assertThat(remainingLabels()).containsExactly("recent-view", "recent-change", "cowatch-old");
  }

  @Test
  @DisplayName("케이스 62 — 파기 전후로 users·user_profiles 행 수가 그대로다")
  void leavesMemberTablesAlone() {
    seedRows();
    long users = coreCount("users");
    long profiles = coreCount("user_profiles");

    purgeJob.purgeExpiredAccessLogs();

    assertThat(coreCount("users")).isEqualTo(users).isEqualTo(1);
    assertThat(coreCount("user_profiles")).isEqualTo(profiles).isEqualTo(1);
  }

  /** users 대상 열람·변경을 2년 1초 전과 1일 전에 하나씩, cowatch_title 3년 전 하나. */
  private void seedRows() {
    Member a = memberA();
    Instant expired = THRESHOLD.minusSeconds(1);
    Instant recent = NOW.minusSeconds(86_400);
    String change = changeDetail(A_NICKNAME, "507311", "아리스", "000001", "사유");
    insertAudit(KYP, "users.view", "users", a.userId(), "old-view", null, expired);
    insertAudit(KYP, "users.nickname_change", "users", a.userId(), "old-change", change, expired);
    insertAudit(KYP, "users.view", "users", a.userId(), "recent-view", null, recent);
    insertAudit(KYP, "users.nickname_change", "users", a.userId(), "recent-change", change, recent);
    insertAudit(
        KYP,
        "cowatch_title.create",
        "cowatch_title",
        a.userId(),
        "cowatch-old",
        "{}",
        NOW.atZone(ZoneOffset.UTC).minusYears(3).toInstant());
  }

  private List<String> remainingLabels() {
    return adminDb
        .sql("SELECT target_label FROM admin_audit_log ORDER BY id")
        .query(String.class)
        .list();
  }
}
