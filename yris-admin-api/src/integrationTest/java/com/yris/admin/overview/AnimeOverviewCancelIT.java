package com.yris.admin.overview;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.job.GuideGenJobFixtures.JobDetail;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 취소 두 통로를 <strong>실제 계약 함수 위에서</strong> 돌린다.
 *
 * <p>함수를 가짜로 갈아 끼우지 않는다. 이 슬라이스가 지는 약속의 절반이 «계약이 거절할 때 어떤 사유로 접히는가»이고, 그 거절은 계약 함수 안에서만 일어난다 — 가짜를
 * 세우면 검사되는 것은 이쪽 분기뿐이고 계약과의 정합은 하나도 확인되지 않는다.
 *
 * <p>요청자 이름은 세션에서 온다. 응답의 스탬프가 그 이름을 그대로 싣는지 보는 것이, 감사 축이 본문이 아니라 인증 컨텍스트에서 온다는 약속의 확인이다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class AnimeOverviewCancelIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    OverviewFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("잡 취소")
  class JobCancel {

    /** 케이스 16 — 도는 잡에 요청을 걸면 접수 스탬프가 응답에 실린다. */
    @Test
    @DisplayName("도는 잡은 200과 접수 스탬프로 답한다")
    void stampsCancelRequest() {
      UUID jobId = insertJob("running");

      assertThat(cancelJob(jobId.toString(), "{\"reason\": \"회차 범위를 잘못 지정\"}"))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.cancelRequestedAt").isNotNull();
                assertThat(body).extractingPath("$.cancelRequestedBy").isEqualTo(ACTOR);
              });
      assertThat(stampedRequesterOf(jobId)).as("계약 함수가 실제로 스탬프를 찍었는가").isEqualTo(ACTOR);
    }

    /** 케이스 17 — 재요청도 성공이고, 실리는 것은 최초 스탬프다(누가 언제 처음 눌렀나가 바뀌지 않는다). */
    @Test
    @DisplayName("이미 접수된 잡에 다시 요청해도 200이고 최초 스탬프가 유지된다")
    void keepsFirstStampOnRepeatedRequest() {
      UUID jobId = insertJob("running");

      MvcTestResult first = cancelJob(jobId.toString(), "{\"reason\": \"첫 요청\"}");
      MvcTestResult second = cancelJob(jobId.toString(), "{\"reason\": \"둘째 요청\"}");

      assertThat(first).hasStatusOk();
      assertThat(second).hasStatusOk();
      assertThat(bodyOf(second)).as("재요청 응답이 최초 스탬프를 그대로 싣는다").isEqualTo(bodyOf(first));
    }

    /** 케이스 18 — 끝난 잡에 요청을 남기면 아무도 읽지 않는 스탬프가 된다. 늦었다는 사실을 그 자리에서 말한다. */
    @Test
    @DisplayName("종단 잡은 409 job-terminal이다")
    void rejectsTerminalJob() {
      UUID jobId = insertJob("succeeded");

      assertThat(cancelJob(jobId.toString(), "{}"))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("job-terminal");
      assertThat(stampedRequesterOf(jobId)).as("거절된 요청은 스탬프를 남기지 않는다").isNull();
    }

    /** 사유는 선택이다 — 도는 잡을 급히 세워야 하는 조작이라 한 단계를 더 끼우지 않는다. */
    @Test
    @DisplayName("사유가 없어도 취소가 접수된다")
    void acceptsCancelWithoutReason() {
      UUID jobId = insertJob("queued");

      assertThat(cancelJob(jobId.toString(), null)).hasStatusOk();
      assertThat(stampedRequesterOf(jobId)).isEqualTo(ACTOR);
    }

    /** 케이스 24 — 목록의 실존 행에서만 부르는 조작이라, 이 응답은 «목록이 낡았다»는 신호다. */
    @Test
    @DisplayName("없는 잡은 404 not-found다")
    void rejectsUnknownJob() {
      assertThat(cancelJob(UUID.randomUUID().toString(), "{}"))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }

    /** 케이스 25 — 형식 위반은 부재가 아니다. «없는 잡»으로 접으면 화면이 목록을 다시 받아도 아무것도 고쳐지지 않는다. */
    @Test
    @DisplayName("식별자 형식이 어긋나면 400 invalid-request다")
    void rejectsMalformedJobIdentifier() {
      assertThat(cancelJob("abc", "{}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    private UUID insertJob(String status) {
      UUID jobId = UUID.randomUUID();
      GuideGenJobFixtures.insertDetailedJob(
          guideGen(),
          jobId,
          ANIME_ID,
          new JobDetail(
              "onboarding",
              status,
              1,
              3,
              false,
              null,
              null,
              null,
              "run-1",
              null,
              null,
              null,
              BASE_TIME));
      return jobId;
    }

    private String stampedRequesterOf(UUID jobId) {
      return guideGen()
          .sql("SELECT cancel_requested_by FROM pipeline_job WHERE job_id = :jobId")
          .param("jobId", jobId)
          .query(String.class)
          .optional()
          .orElse(null);
    }
  }

  @Nested
  @DisplayName("명령 취소")
  class CommandCancel {

    private static final String TARGET_KEY =
        "{\"anime_id\": 21, \"boundary_n\": 1, \"lang\": \"ko\", \"block_type\": \"episode-summary\"}";

    /** 케이스 20 — 회수한 명령은 빈 바디 200이고, 다음 조회의 목록에서 빠진다. */
    @Test
    @DisplayName("미소화 명령을 회수하면 빈 바디 200이고 목록에서 빠진다")
    void cancelsOpenCommand() {
      UUID commandId = insertCommand(true, false);

      assertThat(cancelCommand(commandId.toString(), "{\"reason\": \"대상 회차를 잘못 지정\"}"))
          .hasStatusOk()
          .body()
          .isEmpty();

      assertThat(pendingCommands())
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.items.length()")
          .isEqualTo(0);
      assertThat(cancelReasonOf(commandId)).isEqualTo("대상 회차를 잘못 지정");
    }

    /** 케이스 21 — 공백만 넣어 필수를 우회하는 길을 남기지 않는다. */
    @Test
    @DisplayName("사유가 없거나 공백뿐이면 400 invalid-request다")
    void rejectsMissingReason() {
      UUID commandId = insertCommand(true, false);

      assertThat(cancelCommand(commandId.toString(), "{}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(cancelCommand(commandId.toString(), "{\"reason\": \"   \"}")).hasStatus(400);
      assertThat(cancelCommand(commandId.toString(), null)).hasStatus(400);
      assertThat(cancelReasonOf(commandId)).as("거절된 요청은 아무것도 쓰지 않는다").isNull();
    }

    /** 케이스 22 — 이미 소화된 명령은 취소가 아니라 역방향 명령 적재의 대상이다. */
    @Test
    @DisplayName("이미 소화된 명령은 409 command-consumed다")
    void rejectsConsumedCommand() {
      UUID commandId = insertCommand(false, false);

      assertThat(cancelCommand(commandId.toString(), "{\"reason\": \"되돌리고 싶다\"}"))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("command-consumed");
    }

    /** 케이스 23 — 재취소도 성공이다. 실패로 돌리면 재수행이 곧 오류가 된다. */
    @Test
    @DisplayName("이미 취소된 명령에 다시 취소를 걸어도 200이고 스탬프가 바뀌지 않는다")
    void allowsRepeatedCancel() {
      UUID commandId = insertCommand(true, true);

      assertThat(cancelCommand(commandId.toString(), "{\"reason\": \"다시 취소\"}")).hasStatusOk();

      assertThat(cancelReasonOf(commandId)).as("최초 취소 스탬프가 유지된다").isEqualTo("픽스처 취소");
    }

    /** 케이스 24 — 없는 명령은 부재다. */
    @Test
    @DisplayName("없는 명령은 404 not-found다")
    void rejectsUnknownCommand() {
      assertThat(cancelCommand(UUID.randomUUID().toString(), "{\"reason\": \"회수\"}"))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }

    /** 케이스 25 — 형식 위반은 부재보다 앞선 판정이다. */
    @Test
    @DisplayName("식별자 형식이 어긋나면 400 invalid-request다")
    void rejectsMalformedCommandIdentifier() {
      assertThat(cancelCommand("abc", "{\"reason\": \"회수\"}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    private UUID insertCommand(boolean open, boolean canceled) {
      UUID commandId = UUID.randomUUID();
      if (canceled) {
        OverviewFixtures.insertCanceledCommand(
            guideGen(), commandId, ANIME_ID, "block_regen", TARGET_KEY, BASE_TIME);
      } else if (open) {
        OverviewFixtures.insertOpenCommand(
            guideGen(), commandId, ANIME_ID, "block_regen", TARGET_KEY, BASE_TIME);
      } else {
        OverviewFixtures.insertFulfilledCommand(
            guideGen(), commandId, ANIME_ID, "block_regen", TARGET_KEY, BASE_TIME);
      }
      return commandId;
    }

    private String cancelReasonOf(UUID commandId) {
      return guideGen()
          .sql("SELECT cancel_reason FROM review_command WHERE command_id = :commandId")
          .param("commandId", commandId)
          .query(String.class)
          .optional()
          .orElse(null);
    }

    private MvcTestResult pendingCommands() {
      return mvc.get()
          .uri("/v1/anime/%d/pending-commands".formatted(ANIME_ID))
          .session(session())
          .exchange();
    }
  }

  /** 응답 본문 원문 — 두 번의 취소 요청이 같은 스탬프를 내는지 문자 단위로 대조한다. */
  private static String bodyOf(MvcTestResult result) {
    return new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8);
  }

  private MvcTestResult cancelJob(String jobId, String body) {
    return post("/v1/jobs/%s/cancel".formatted(jobId), body);
  }

  private MvcTestResult cancelCommand(String commandId, String body) {
    return post("/v1/commands/%s/cancel".formatted(commandId), body);
  }

  private MvcTestResult post(String uri, String body) {
    if (body == null) {
      return mvc.post().uri(uri).session(session()).exchange();
    }
    return mvc.post()
        .uri(uri)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(session())
        .exchange();
  }

  /** 방금 발급된 세션 — 실제 시계 위에서 만료되지 않은 값이어야 한다. */
  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
