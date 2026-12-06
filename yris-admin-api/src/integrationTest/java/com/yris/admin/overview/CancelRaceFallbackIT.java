package com.yris.admin.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.JobStatusViewRepository;
import com.yris.admin.crossdb.guidegen.repository.JobStatusViewRepository.JobCancelStateRow;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.job.GuideGenJobFixtures.JobDetail;
import com.yris.admin.overview.dto.interdomain.command.CancelJobCommand;
import com.yris.admin.overview.dto.interdomain.command.CancelReviewCommand;
import com.yris.admin.overview.exception.AnimeOverviewException;
import com.yris.admin.overview.service.AnimeOverviewService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 사전 판정과 계약 호출 <strong>사이</strong>에 상태가 바뀌면 어떻게 되는가.
 *
 * <p>정상 경로에서는 부르기 전에 상태를 읽어 4xx로 선차단하므로 계약 함수의 거절은 나오지 않는다. 그런데 그 판정과 호출 사이에는 짧은 창이 있고, 러너가 잡을 끝내거나
 * 후속 잡이 명령을 집어 가는 일이 실제로 그 창에서 일어난다 — 그 경합이 5xx로 새면 화면은 사람에게 «다시 시도하라»고 말하지만 다시 시도해도 결과는 같다.
 *
 * <p>경합을 시간으로 재현할 수는 없으므로 <strong>판정만 낡게</strong> 만든다: 판정 조회를 가짜로 갈아 끼워 «아직 도는 중»이라고 답하게 하고,
 * 데이터베이스에는 이미 끝난 잡을 둔다. 계약 함수는 진짜라서 진짜 거절을 던지고, 그 문면이 제 사유로 접히는지가 이 검사의 대상이다.
 */
@PostgresSpringBootTest
class CancelRaceFallbackIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = "admin-example";

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private AnimeOverviewService animeOverviewService;

  @MockitoBean private JobStatusViewRepository jobStatusViewRepository;

  @MockitoBean private AdminActivityViewRepository adminActivityViewRepository;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    OverviewFixtures.clear(guideGen());
  }

  /** 케이스 19 — 판정 통과 뒤 종단 전이가 끼면 계약 거절이 409로 접힌다. */
  @Test
  @DisplayName("판정 뒤 잡이 끝나 버리면 계약 거절이 409 job-terminal로 접힌다")
  void mapsJobTerminalRejectionFromContract() {
    UUID jobId = UUID.randomUUID();
    GuideGenJobFixtures.insertDetailedJob(
        guideGen(),
        jobId,
        ANIME_ID,
        new JobDetail(
            "onboarding",
            "succeeded",
            1,
            3,
            false,
            1,
            3,
            false,
            null,
            null,
            null,
            null,
            BASE_TIME));
    JobCancelStateRow staleState = runningState();
    given(jobStatusViewRepository.findCancelState(jobId)).willReturn(Optional.of(staleState));

    assertThatThrownBy(
            () ->
                animeOverviewService.cancelJob(new CancelJobCommand(jobId.toString(), null, ACTOR)))
        .isInstanceOfSatisfying(
            AnimeOverviewException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.JOB_TERMINAL));
  }

  /** 판정 뒤 잡 자체가 사라진 경우도 부재로 접힌다 — 같은 창에서 나오는 다른 갈래다. */
  @Test
  @DisplayName("판정 뒤 잡이 사라지면 계약 거절이 404 not-found로 접힌다")
  void mapsJobMissingRejectionFromContract() {
    UUID jobId = UUID.randomUUID();
    JobCancelStateRow staleState = runningState();
    given(jobStatusViewRepository.findCancelState(jobId)).willReturn(Optional.of(staleState));

    assertThatThrownBy(
            () ->
                animeOverviewService.cancelJob(new CancelJobCommand(jobId.toString(), null, ACTOR)))
        .isInstanceOfSatisfying(
            AnimeOverviewException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND));
  }

  /** 명령 쪽 같은 창 — 판정 뒤 후속 잡이 명령을 집어 가면 소화 거절이 409로 접힌다. */
  @Test
  @DisplayName("판정 뒤 명령이 소화되면 계약 거절이 409 command-consumed로 접힌다")
  void mapsCommandConsumedRejectionFromContract() {
    UUID commandId = UUID.randomUUID();
    OverviewFixtures.insertFulfilledCommand(
        guideGen(),
        commandId,
        ANIME_ID,
        "block_regen",
        "{\"anime_id\": 21, \"boundary_n\": 1, \"lang\": \"ko\", \"block_type\": \"episode-summary\"}",
        BASE_TIME);
    AdminActivityView staleCommand = openCommand();
    given(adminActivityViewRepository.findById(commandId)).willReturn(Optional.of(staleCommand));

    assertThatThrownBy(
            () ->
                animeOverviewService.cancelReviewCommand(
                    new CancelReviewCommand(commandId.toString(), "회수", ACTOR)))
        .isInstanceOfSatisfying(
            AnimeOverviewException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.COMMAND_CONSUMED));
  }

  /** 아직 도는 중이라고 말하는 낡은 판정. */
  private static JobCancelStateRow runningState() {
    JobCancelStateRow state = mock(JobCancelStateRow.class);
    given(state.getStatus()).willReturn("running");
    return state;
  }

  /** 아직 아무 일도 없었다고 말하는 낡은 판정. */
  private static AdminActivityView openCommand() {
    AdminActivityView command = mock(AdminActivityView.class);
    given(command.getActivityState()).willReturn(AdminActivityView.STATE_OPEN);
    return command;
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
