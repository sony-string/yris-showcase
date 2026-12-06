package com.yris.admin.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.job.dto.interdomain.command.LaunchJobCommand;
import com.yris.admin.job.dto.interdomain.command.LaunchJobCommand.EpisodeRangeInput;
import com.yris.admin.job.exception.AnimeJobException;
import com.yris.admin.job.service.AnimeJobService;
import com.yris.admin.review.FactFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.ErrorResponseException;
import software.amazon.awssdk.services.ecs.EcsClient;
import software.amazon.awssdk.services.ecs.model.ContainerOverride;
import software.amazon.awssdk.services.ecs.model.EcsException;
import software.amazon.awssdk.services.ecs.model.RunTaskRequest;
import software.amazon.awssdk.services.ecs.model.RunTaskResponse;
import software.amazon.awssdk.services.ecs.model.Task;

/**
 * 발주 검증 체인과 파라미터 조립을 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>실행 기반 클라이언트만 가짜로 갈아 끼운다 — 실 AWS 호출은 0이고, 그 대신 <strong>무엇을 보내려 했는지</strong>를 붙잡아 계약과 대조한다. 검증
 * 재료는 진짜 뷰에서 읽으므로 «화면이 실행 가능하다고 그린 작품을 서버가 거절하는» 어긋남이 여기서 드러난다.
 *
 * <p>발주는 DB에 아무것도 쓰지 않는다. 그래서 실패 케이스마다 확인하는 것은 «되돌렸는가»가 아니라 <strong>애초에 태우지 않았는가</strong>다.
 */
@PostgresSpringBootTest
class AnimeJobLaunchIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = "admin-example";
  private static final String COMMAND_ONE = "1b4e28ba-2fa1-11d2-883f-0016d3cca427";
  private static final String COMMAND_TWO = "6fa459ea-ee8a-3ca4-894e-db77e160355e";

  @Autowired private AnimeJobService animeJobService;

  @MockitoBean private EcsClient ecsClient;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  /** 기본은 «접수됨»이다 — 거절·장애는 그것을 보는 테스트가 각자 덮어쓴다. */
  @BeforeEach
  void runTaskIsAccepted() {
    given(ecsClient.runTask(any(RunTaskRequest.class)))
        .willReturn(
            RunTaskResponse.builder()
                .tasks(Task.builder().taskArn("arn:aws:ecs:task/pipeline/1").build())
                .build());
  }

  @AfterEach
  void clearFixtures() {
    GuideGenJobFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("유형 판별")
  class JobTypeDecision {

    /** 시작이 1이면 유형은 진행 상태를 보지 않는다 — 1화부터 다시 만드는 잡이다. */
    @Test
    @DisplayName("시작 1을 지정하면 온보딩이고 구간이 그대로 실린다")
    void resolvesOnboardingWhenStartIsOne() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      animeJobService.launch(command(range(1, 10), List.of()));

      assertThat(command())
          .containsSubsequence("--job-type", "onboarding")
          .containsSubsequence("--episode-range", "1-10");
    }

    /** 채널을 하나로 두는 것이 계약이다 — 환경변수까지 실으면 «어느 값을 봤나»가 우선순위 해석 문제가 된다. */
    @Test
    @DisplayName("파라미터는 명령줄 인자 한 채널로만 가고 배열은 플래그부터 시작한다")
    void sendsParametersThroughArgumentsOnly() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      animeJobService.launch(command(range(1, 10), List.of()));

      assertThat(command().getFirst()).as("엔트리포인트는 태스크 정의 몫이다").isEqualTo("--job-type");
      assertThat(containerOverride().environment()).as("env 채널은 쓰지 않는다").isEmpty();
      assertThat(command()).doesNotContain("--source-toggles");
    }

    @Test
    @DisplayName("구간을 생략하고 성공 이력이 없으면 온보딩이고 구간 플래그가 없다")
    void resolvesOnboardingWhenRangeOmittedWithoutHistory() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      animeJobService.launch(command(null, List.of()));

      assertThat(command())
          .containsSubsequence("--job-type", "onboarding")
          .doesNotContain("--episode-range");
    }

    /** 구간을 생략한 증분은 파이프라인이 시작점을 산출한다 — 서버가 값을 지어내면 그 산출과 두 벌이 된다. */
    @Test
    @DisplayName("구간을 생략하고 성공 이력이 있으면 증분이고 구간 플래그가 없다")
    void resolvesIncrementalWhenRangeOmittedWithHistory() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      animeJobService.launch(command(null, List.of()));

      assertThat(command())
          .containsSubsequence("--job-type", "incremental")
          .doesNotContain("--episode-range");
    }

    @Test
    @DisplayName("시작이 1보다 크면 증분이고 구간이 그대로 실린다")
    void resolvesIncrementalWhenStartIsAfterTheFirstEpisode() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      animeJobService.launch(command(range(8, 17), List.of()));

      assertThat(command())
          .containsSubsequence("--job-type", "incremental")
          .containsSubsequence("--episode-range", "8-17");
    }

    /** 이미 만든 회차를 다시 만드는 것은 정상 운영이다 — 소스가 고쳐졌거나 결과가 나빴을 때의 유일한 수단이다. */
    @Test
    @DisplayName("진행 이력이 있는 작품에 1화부터를 요청해도 거절하지 않는다")
    void allowsReonboarding() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      assertThatCode(() -> animeJobService.launch(command(range(1, 10), List.of())))
          .doesNotThrowAnyException();
      assertThat(command()).containsSubsequence("--job-type", "onboarding");
    }
  }

  /**
   * 개요 탭의 반영 실행이 쓰는 경로 — 만든 회차를 다시 접으며 명령을 소화하고, 새 회차는 만들지 않는다.
   *
   * <p>판별식으로는 이 잡을 낼 수 없다. 구간을 생략하면 파이프라인이 끝을 소스 최신으로 잡고, 1화부터를 지정하면 온보딩이 되어 명령이 소화되지 않는다.
   */
  @Nested
  @DisplayName("증분 명시")
  class ExplicitIncremental {

    @Test
    @DisplayName("구간을 생략하면 1화부터 진행 총합까지의 증분이다")
    void pinsRangeToProgressWhenOmitted() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      animeJobService.launch(incremental(null, List.of()));

      assertThat(command())
          .containsSubsequence("--job-type", "incremental")
          .containsSubsequence("--episode-range", "1-7");
    }

    /** 판별식이었다면 온보딩이 됐을 요청이다 — 명시가 그 판별을 건너뛴다는 것이 이 경로의 전부다. */
    @Test
    @DisplayName("1화부터를 지정해도 온보딩이 아니라 증분이고 구간이 그대로 실린다")
    void keepsIncrementalWhenStartIsOne() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      animeJobService.launch(incremental(range(1, 10), List.of()));

      assertThat(command())
          .containsSubsequence("--job-type", "incremental")
          .containsSubsequence("--episode-range", "1-10");
    }

    @Test
    @DisplayName("명령 범위를 함께 보내면 고정 구간과 함께 실린다")
    void carriesCommandScopeWithPinnedRange() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      animeJobService.launch(incremental(null, List.of(COMMAND_ONE)));

      assertThat(command())
          .containsSubsequence("--episode-range", "1-7")
          .containsSubsequence("--command-scope", COMMAND_ONE);
    }

    /** 다시 접을 회차가 없다. 그대로 태우면 파이프라인이 거부하고 그 사유는 실패한 잡 행으로만 남는다. */
    @Test
    @DisplayName("성공 이력이 없으면 400 invalid-episode-range이고 태우지 않는다")
    void rejectsWithoutSucceededHistory() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      assertRejected(incremental(null, List.of()), ErrorCode.INVALID_EPISODE_RANGE);
    }

    @Test
    @DisplayName("증분이 아닌 유형을 명시하면 400 invalid-request다")
    void rejectsOtherJobTypes() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      assertRejected(
          new LaunchJobCommand(ANIME_ID, "onboarding", null, List.of(), ACTOR),
          ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("사실만 반영")
  class FactApply {

    /** 케이스 28. */
    @Test
    @DisplayName("열린 원천 사실 명령이 있으면 유형·작품·발주자만 실어 태운다")
    void launchesWithJobTypeOnly() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);
      sourceRemoval();

      animeJobService.launch(factApply(null, List.of()));

      assertThat(command())
          .containsExactly(
              "--job-type",
              "fact_apply",
              "--anime-id",
              String.valueOf(ANIME_ID),
              "--requested-by",
              ACTOR);
    }

    /** 케이스 29 — 반영할 원천 사실 명령이 없다. */
    @Test
    @DisplayName("열린 원천 사실 명령이 0건·비원천 명령만·소화·취소된 것만이면 409 no-pending-fact-commands다")
    void rejectsWithoutOpenSourceCommands() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);
      assertRejected(factApply(null, List.of()), ErrorCode.NO_PENDING_FACT_COMMANDS);

      FactFixtures.enqueue(
          guideGen(),
          FactFixtures.targetKey(ANIME_ID, 7, "timeline"),
          "{\"view_path\": \"timeline.0\", \"corrected_fields\": {\"title\": \"T\"}}",
          ACTOR);
      assertRejected(factApply(null, List.of()), ErrorCode.NO_PENDING_FACT_COMMANDS);

      UUID consumed = sourceRemoval();
      guideGen()
          .sql(
              "UPDATE review_command SET fulfilled = true, fulfilled_at = now() WHERE command_id = :id")
          .param("id", consumed)
          .update();
      UUID canceled = sourceRemoval();
      guideGen()
          .sql(
              "UPDATE review_command SET canceled_at = now(), canceled_by = 'admin-example'"
                  + " WHERE command_id = :id")
          .param("id", canceled)
          .update();
      assertRejected(factApply(null, List.of()), ErrorCode.NO_PENDING_FACT_COMMANDS);
    }

    @Test
    @DisplayName("성공 이력이 없으면 명령이 있어도 409 no-pending-fact-commands다")
    void rejectsWithoutSucceededHistory() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      sourceRemoval();

      assertRejected(factApply(null, List.of()), ErrorCode.NO_PENDING_FACT_COMMANDS);
    }

    /** 범위·명령 범위는 UUID 형식 검사보다 먼저 걸린다. */
    @Test
    @DisplayName("구간이나 명령 범위를 함께 보내면 400 invalid-request다")
    void rejectsRangeAndScope() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);
      sourceRemoval();

      assertRejected(factApply(range(1, 7), List.of()), ErrorCode.INVALID_REQUEST);
      assertRejected(factApply(null, List.of(COMMAND_ONE)), ErrorCode.INVALID_REQUEST);
      assertRejected(factApply(null, List.of("not-a-uuid")), ErrorCode.INVALID_REQUEST);
    }

    @Test
    @DisplayName("진행 중 잡은 409 active-job-exists, 철회된 작품은 409 anime-ineligible이 대기 명령 검사보다 먼저다")
    void eligibilityComesFirst() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);
      GuideGenJobFixtures.insertJob(guideGen(), ANIME_ID, "running", null, null, null);
      assertRejected(factApply(null, List.of()), ErrorCode.ACTIVE_JOB_EXISTS);

      GuideGenJobFixtures.clear(guideGen());
      GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), ANIME_ID);
      assertRejected(factApply(null, List.of()), ErrorCode.ANIME_INELIGIBLE);
    }

    /** 케이스 30 — 소화 실패 기록은 파이프라인이 다시 시도할 명령이라 센다. */
    @Test
    @DisplayName("소화 실패 기록이 있는 열린 명령 하나로도 발주된다")
    void countsCommandsWithDigestFailure() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);
      FactFixtures.markDigestFailure(guideGen(), sourceRemoval(), "CorrectionItemStale");

      assertThatCode(() -> animeJobService.launch(factApply(null, List.of())))
          .doesNotThrowAnyException();
      assertThat(command()).containsSubsequence("--job-type", "fact_apply");
    }

    private UUID sourceRemoval() {
      return FactFixtures.enqueue(
          guideGen(),
          FactFixtures.targetKey(ANIME_ID, 7, "timeline"),
          "{\"fold_key\": \"21:timeline:a\", \"episode_ordinal\": 7, \"remove\": true}",
          ACTOR);
    }
  }

  @Nested
  @DisplayName("명령 범위")
  class CommandScope {

    @Test
    @DisplayName("여러 명령은 콤마로 이어 한 값으로 보낸다")
    void joinsCommandIdentifiersWithComma() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      animeJobService.launch(command(null, List.of(COMMAND_ONE, COMMAND_TWO)));

      assertThat(command()).containsSubsequence("--command-scope", COMMAND_ONE + "," + COMMAND_TWO);
    }

    /** 빈 값을 보내면 «소화할 명령이 없다»가 되어 미소화 전부를 소화하는 기본 동작이 사라진다. */
    @Test
    @DisplayName("빈 배열은 생략과 같아 플래그째 빠진다")
    void treatsEmptyScopeAsOmitted() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      animeJobService.launch(command(null, List.of()));

      assertThat(command()).doesNotContain("--command-scope");
    }

    /** 실존 대조를 하지 않는다 — 목록을 받은 시점과 실행 시점 사이에 소화된 명령이 정상 발주를 막으면 안 된다. */
    @Test
    @DisplayName("이미 소화됐거나 없는 명령 식별자도 그대로 실어 보낸다")
    void acceptsStaleCommandIdentifiers() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      assertThatCode(() -> animeJobService.launch(command(null, List.of(COMMAND_ONE))))
          .doesNotThrowAnyException();
      assertThat(command()).containsSubsequence("--command-scope", COMMAND_ONE);
    }

    @Test
    @DisplayName("UUID 형식이 아닌 원소는 400 invalid-request다")
    void rejectsNonUuidScopeElement() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      assertRejected(command(null, List.of("abc")), ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("회차 구간 검증")
  class EpisodeRangeValidation {

    @Test
    @DisplayName("역순 구간은 400 invalid-episode-range다")
    void rejectsReversedRange() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      assertRejected(command(range(9, 3), List.of()), ErrorCode.INVALID_EPISODE_RANGE);
    }

    /** 소수점이 붙은 값을 잘라서 받으면 «비정수는 거절»이라는 규칙이 조용히 사라진다. */
    @Test
    @DisplayName("비양수·비정수 구간은 400 invalid-episode-range다")
    void rejectsNonPositiveAndFractionalRange() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      assertRejected(command(range(0, 5), List.of()), ErrorCode.INVALID_EPISODE_RANGE);
      assertRejected(
          command(new EpisodeRangeInput(new BigDecimal("3.5"), BigDecimal.valueOf(7)), List.of()),
          ErrorCode.INVALID_EPISODE_RANGE);
    }

    @Test
    @DisplayName("시작이 상한을 넘으면 400 invalid-episode-range다")
    void rejectsStartBeyondTheUpperBound() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      assertRejected(command(range(9, 18), List.of()), ErrorCode.INVALID_EPISODE_RANGE);
    }

    @Test
    @DisplayName("상한 경계(진행 총합 + 1)는 통과한다")
    void acceptsStartAtTheUpperBound() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 7);

      assertThatCode(() -> animeJobService.launch(command(range(8, 17), List.of())))
          .doesNotThrowAnyException();
    }

    /** 성공 이력이 없는 작품의 상한은 1이다 — 만들지 않은 회차를 건너뛴 발주가 성립하지 않는다. */
    @Test
    @DisplayName("성공 이력이 없으면 상한이 1이라 2화부터는 거절이다")
    void rejectsSecondEpisodeStartWithoutHistory() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      assertRejected(command(range(2, 11), List.of()), ErrorCode.INVALID_EPISODE_RANGE);
    }
  }

  @Nested
  @DisplayName("적격·활성 잡·부재")
  class Eligibility {

    @Test
    @DisplayName("철회된 작품은 409 anime-ineligible이다")
    void rejectsWithdrawnAnime() {
      GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), ANIME_ID);

      assertRejected(command(range(1, 10), List.of()), ErrorCode.ANIME_INELIGIBLE);
    }

    @Test
    @DisplayName("필수 재료가 결손인 작품은 409 anime-ineligible이다")
    void rejectsIncompleteAnime() {
      GuideGenJobFixtures.registerIncompleteAnime(guideGen(), ANIME_ID);

      assertRejected(command(range(1, 10), List.of()), ErrorCode.ANIME_INELIGIBLE);
    }

    @Test
    @DisplayName("활성 잡이 있으면 409 active-job-exists다")
    void rejectsWhenAnActiveJobExists() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      GuideGenJobFixtures.insertJob(guideGen(), ANIME_ID, "queued", 1, 10, null);

      assertRejected(command(range(1, 10), List.of()), ErrorCode.ACTIVE_JOB_EXISTS);
    }

    /** 부재 판정이 적격 판정의 전제다 — «없는 작품이 부적격인가»라는 답할 수 없는 판정을 만들지 않는다. */
    @Test
    @DisplayName("등록 목록에 없는 작품은 404 not-found다")
    void rejectsUnregisteredAnime() {
      assertRejected(command(range(1, 10), List.of()), ErrorCode.NOT_FOUND);
    }

    /**
     * 경로 식별자가 양수가 아니면 부재가 아니라 형식 위반이다.
     *
     * <p>«없는 작품»으로 접으면 화면은 목록을 다시 받아 보라고 안내하지만, 실제 원인은 호출 조립이라 그 안내가 아무것도 고치지 못한다. 문자열이 섞인 경로는
     * 프레임워크가 먼저 거르므로 여기서 보는 것은 0·음수다.
     */
    @Test
    @DisplayName("경로 식별자가 양수가 아니면 400 invalid-request다")
    void rejectsNonPositiveAnimeId() {
      assertThatThrownBy(
              () ->
                  animeJobService.launch(
                      new LaunchJobCommand(0L, null, range(1, 10), List.of(), ACTOR)))
          .isInstanceOfSatisfying(
              AnimeJobException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
      then(ecsClient).should(never()).runTask(any(RunTaskRequest.class));
    }

    /** 순서가 흔들리면 같은 요청이 상황에 따라 다른 슬러그를 받고, 화면은 어느 사유를 표시할지 정하지 못한다. */
    @Test
    @DisplayName("적격 위반과 상한 초과가 함께면 적격 위반이 먼저 나간다")
    void reportsEligibilityBeforeUpperBound() {
      GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), ANIME_ID);

      assertRejected(command(range(9, 18), List.of()), ErrorCode.ANIME_INELIGIBLE);
    }
  }

  @Nested
  @DisplayName("접수")
  class Dispatch {

    /** 본문으로 받으면 누구든 남의 이름으로 잡을 태울 수 있고, 그 이름이 잡 기록에 그대로 남는다. */
    @Test
    @DisplayName("발주자 이름이 인증 컨텍스트에서 실린다")
    void carriesRequestedBy() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);

      animeJobService.launch(command(range(1, 10), List.of()));

      assertThat(command()).containsSubsequence("--requested-by", ACTOR);
      assertThat(command()).containsSubsequence("--anime-id", String.valueOf(ANIME_ID));
    }

    /** 접수 실패면 잡 자체가 없다 — 그래서 사람이 그대로 다시 태우는 것이 안전하고, 슬러그도 붙이지 않는다. */
    @Test
    @DisplayName("접수가 실패하면 5xx이고 잡은 만들어지지 않는다")
    void reportsServerErrorWhenRunTaskFails() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      willThrow(EcsException.builder().message("throttled").build())
          .given(ecsClient)
          .runTask(any(RunTaskRequest.class));

      assertThatThrownBy(() -> animeJobService.launch(command(range(1, 10), List.of())))
          .isInstanceOfSatisfying(
              ErrorResponseException.class,
              exception -> assertThat(exception.getStatusCode().is5xxServerError()).isTrue());

      assertThat(jobCount()).as("어드민은 잡 행을 쓰지 않는다 — 접수 실패면 잡이 없다").isZero();
    }

    /** 실행 기반이 배치 실패를 응답 안의 목록으로 돌려주므로, 그것을 보지 않으면 «태우지 못했는데 성공»이 된다. */
    @Test
    @DisplayName("태스크가 뜨지 않은 응답도 접수 실패다")
    void reportsServerErrorWhenNoTaskStarts() {
      GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
      given(ecsClient.runTask(any(RunTaskRequest.class)))
          .willReturn(RunTaskResponse.builder().build());

      assertThatThrownBy(() -> animeJobService.launch(command(range(1, 10), List.of())))
          .isInstanceOf(ErrorResponseException.class);
    }
  }

  private void assertRejected(LaunchJobCommand command, ErrorCode expected) {
    assertThatThrownBy(() -> animeJobService.launch(command))
        .isInstanceOfSatisfying(
            AnimeJobException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
    then(ecsClient).should(never()).runTask(any(RunTaskRequest.class));
  }

  private static LaunchJobCommand command(EpisodeRangeInput range, List<String> commandScope) {
    return new LaunchJobCommand(ANIME_ID, null, range, commandScope, ACTOR);
  }

  private static LaunchJobCommand factApply(EpisodeRangeInput range, List<String> commandScope) {
    return new LaunchJobCommand(ANIME_ID, "fact_apply", range, commandScope, ACTOR);
  }

  private static LaunchJobCommand incremental(EpisodeRangeInput range, List<String> commandScope) {
    return new LaunchJobCommand(ANIME_ID, "incremental", range, commandScope, ACTOR);
  }

  private static EpisodeRangeInput range(int start, int end) {
    return new EpisodeRangeInput(BigDecimal.valueOf(start), BigDecimal.valueOf(end));
  }

  /** 실행 기반에 실제로 넘어간 명령줄 인자. */
  private List<String> command() {
    return containerOverride().command();
  }

  private ContainerOverride containerOverride() {
    ArgumentCaptor<RunTaskRequest> captor = ArgumentCaptor.forClass(RunTaskRequest.class);
    then(ecsClient).should().runTask(captor.capture());
    return captor.getValue().overrides().containerOverrides().getFirst();
  }

  private long jobCount() {
    return guideGen().sql("SELECT count(*) FROM pipeline_job").query(Long.class).single();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
