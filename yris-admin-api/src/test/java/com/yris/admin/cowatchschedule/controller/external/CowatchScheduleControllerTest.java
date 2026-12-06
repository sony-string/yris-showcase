package com.yris.admin.cowatchschedule.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.cowatchschedule.dto.interdomain.command.CancelCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.command.CreateCowatchScheduleSlotCommand;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleResult;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult;
import com.yris.admin.cowatchschedule.dto.interdomain.result.CowatchScheduleSlotResult.Status;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import com.yris.admin.cowatchschedule.service.CowatchScheduleService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import jakarta.persistence.PersistenceException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.InvalidDataAccessResourceUsageException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * 편성표 엔드포인트의 HTTP 경계 — 응답 모양(고정 칸 이름·순서·null 키), 본문·경로·행위자를 받은 그대로 넘기는가, 서비스 슬러그가 그대로 나가는가, 서비스에 닿기
 * 전에 끊기는 요청과 DB 실패 503.
 */
@WebMvcTest(CowatchScheduleController.class)
@Import(AdminSessionTestSupport.class)
class CowatchScheduleControllerTest {

  private static final String PATH = "/v1/cowatch-schedule";
  private static final UUID SLOT = UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a");
  private static final UUID MEMBER = UUID.fromString("0199a4e7-7c3b-7d21-9f40-2b6c1e8a5e01");

  private static final String BODY =
      """
      {"cowatchTitleId":3,"episodeRange":{"startCowatchEpisodeId":10,"endCowatchEpisodeId":11},
       "startsAt":"2026-10-28T21:00:00+09:00"}
      """;

  /** 운영 편성 — 예정·취소 가능, 포스터 없음. */
  private static final CowatchScheduleSlotResult OPERATOR =
      new CowatchScheduleSlotResult(
          SLOT,
          Instant.parse("2026-10-28T12:00:00Z"),
          Instant.parse("2026-10-28T12:52:00Z"),
          Instant.parse("2026-10-28T11:00:00Z"),
          new CowatchScheduleSlotResult.Anime(3, "진격의 거인", null),
          new CowatchScheduleSlotResult.EpisodeRange(
              new CowatchScheduleSlotResult.Episode(10, 1, 1),
              new CowatchScheduleSlotResult.Episode(11, null, null)),
          null,
          Status.SCHEDULED,
          null,
          true,
          "NETFLIX");

  /** 회원 편성 — 진행 중, 방 있음. */
  private static final CowatchScheduleSlotResult MEMBER_SLOT =
      new CowatchScheduleSlotResult(
          UUID.fromString("0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b"),
          Instant.parse("2026-10-28T13:00:00Z"),
          Instant.parse("2026-10-28T13:26:00Z"),
          Instant.parse("2026-10-28T12:00:00Z"),
          new CowatchScheduleSlotResult.Anime(7, null, "https://cdn.test/covers/7.jpg"),
          new CowatchScheduleSlotResult.EpisodeRange(
              new CowatchScheduleSlotResult.Episode(70, 1, 1),
              new CowatchScheduleSlotResult.Episode(70, 1, 1)),
          new CowatchScheduleSlotResult.ScheduledBy(MEMBER, "이리스", "123456"),
          Status.LIVE,
          "r_0193f7a26c1e7b3d9a401f2e3d4c5b6f",
          false,
          "NETFLIX");

  private static final String OPERATOR_JSON =
      """
      {"slotId":"0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6a","startsAt":"2026-10-28T12:00:00Z",
       "endsAt":"2026-10-28T12:52:00Z","opensAt":"2026-10-28T11:00:00Z",
       "anime":{"cowatchTitleId":3,"title":"진격의 거인","coverAssetUrl":null},
       "episodeRange":{"start":{"cowatchEpisodeId":10,"season":1,"episode":1},
                       "end":{"cowatchEpisodeId":11,"season":null,"episode":null}},
       "scheduledBy":null,"status":"SCHEDULED","roomId":null,"deletable":true,
       "provider":"NETFLIX"}
      """;

  @Autowired private MockMvcTester mvc;

  @MockitoBean private CowatchScheduleService scheduleService;

  private MvcTestResult get() {
    return mvc.get().uri(PATH).session(authenticatedSession()).exchange();
  }

  private MvcTestResult post(MediaType type, String body) {
    return mvc.post()
        .uri(PATH + "/slots")
        .session(authenticatedSession())
        .contentType(type)
        .content(body)
        .exchange();
  }

  private MvcTestResult delete(String slotId) {
    return mvc.delete().uri(PATH + "/slots/" + slotId).session(authenticatedSession()).exchange();
  }

  @Test
  @DisplayName("조회 — 고정 칸 이름·순서, null 칸도 키가 남고, 시각은 UTC Z 문자열")
  void rendersWeek() {
    given(scheduleService.week())
        .willReturn(
            new CowatchScheduleResult(
                Instant.parse("2026-10-25T15:00:00Z"),
                Instant.parse("2026-11-01T15:00:00Z"),
                List.of(OPERATOR, MEMBER_SLOT)));

    assertThat(get())
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(
            """
            {"weekStart":"2026-10-25T15:00:00Z","weekEnd":"2026-11-01T15:00:00Z","slots":[%s,
             {"slotId":"0193f7a2-6c1e-7b3d-9a40-1f2e3d4c5b6b","startsAt":"2026-10-28T13:00:00Z",
              "endsAt":"2026-10-28T13:26:00Z","opensAt":"2026-10-28T12:00:00Z",
              "anime":{"cowatchTitleId":7,"title":null,"coverAssetUrl":"https://cdn.test/covers/7.jpg"},
              "episodeRange":{"start":{"cowatchEpisodeId":70,"season":1,"episode":1},
                              "end":{"cowatchEpisodeId":70,"season":1,"episode":1}},
              "scheduledBy":{"userId":"0199a4e7-7c3b-7d21-9f40-2b6c1e8a5e01","nickname":"이리스",
                             "nicknameCode":"123456"},
              "status":"LIVE","roomId":"r_0193f7a26c1e7b3d9a401f2e3d4c5b6f","deletable":false,
              "provider":"NETFLIX"}]}
            """
                .formatted(OPERATOR_JSON));
  }

  @Test
  @DisplayName("넣기 — 200 + Slot 한 칸, 본문은 원문 그대로·행위자는 세션(본문의 actorName 무시)")
  void createsSlot() {
    given(scheduleService.create(any())).willReturn(OPERATOR);

    assertThat(
            post(
                MediaType.APPLICATION_JSON,
                BODY.replace("{\"cowatch", "{\"actorName\":\"evil\",\"cowatch")))
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(OPERATOR_JSON);

    ArgumentCaptor<CreateCowatchScheduleSlotCommand> captor =
        ArgumentCaptor.forClass(CreateCowatchScheduleSlotCommand.class);
    then(scheduleService).should().create(captor.capture());
    assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    assertThat(captor.getValue().body().path("cowatchTitleId").asLong()).isEqualTo(3);
    assertThat(captor.getValue().body().path("startsAt").asString())
        .isEqualTo("2026-10-28T21:00:00+09:00");
  }

  @Test
  @DisplayName("취소 — 200 {}, 경로 원문 그대로(UUID 꼴 검사는 서비스)·행위자는 세션")
  void cancelsSlot() {
    assertThat(delete("not-a-uuid")).hasStatusOk().bodyJson().isStrictlyEqualTo("{}");

    ArgumentCaptor<CancelCowatchScheduleSlotCommand> captor =
        ArgumentCaptor.forClass(CancelCowatchScheduleSlotCommand.class);
    then(scheduleService).should().cancel(captor.capture());
    assertThat(captor.getValue())
        .isEqualTo(new CancelCowatchScheduleSlotCommand("not-a-uuid", ACCOUNT_ID));
  }

  @Test
  @DisplayName("JSON 이 아닌 본문은 415 invalid-request, 깨진 JSON·빈 본문은 400 invalid-request — 서비스 0회")
  void rejectsBeforeService() {
    assertThat(post(MediaType.TEXT_PLAIN, BODY))
        .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    for (String body : new String[] {"{\"cowatchTitleId\":", ""}) {
      assertThat(post(MediaType.APPLICATION_JSON, body))
          .as("[%s]", body)
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
    verifyNoInteractions(scheduleService);
  }

  @Test
  @DisplayName("서비스 슬러그는 상태·type 그대로 — 422 넷·409 셋·404")
  void passesSlugs() {
    List<Object[]> cases =
        List.of(
            new Object[] {
              CowatchScheduleException.startInvalid("x"),
              HttpStatus.UNPROCESSABLE_CONTENT,
              "cowatch-schedule-start-invalid"
            },
            new Object[] {
              CowatchScheduleException.animeUnavailable(),
              HttpStatus.UNPROCESSABLE_CONTENT,
              "cowatch-schedule-anime-unavailable"
            },
            new Object[] {
              CowatchScheduleException.episodeInvalid("x"),
              HttpStatus.UNPROCESSABLE_CONTENT,
              "cowatch-schedule-episode-invalid"
            },
            new Object[] {
              CowatchScheduleException.slotOverlap(),
              HttpStatus.CONFLICT,
              "cowatch-schedule-slot-overlap"
            },
            new Object[] {
              CowatchScheduleException.invalidRequest("startsAt"),
              HttpStatus.BAD_REQUEST,
              "invalid-request"
            });
    for (Object[] row : cases) {
      reset(scheduleService);
      willThrow((CowatchScheduleException) row[0]).given(scheduleService).create(any());
      assertThat(post(MediaType.APPLICATION_JSON, BODY))
          .as((String) row[2])
          .hasStatus((HttpStatus) row[1])
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(row[2]);
    }
    List<Object[]> cancelCases =
        List.of(
            new Object[] {
              CowatchScheduleException.slotNotFound(),
              HttpStatus.NOT_FOUND,
              "cowatch-schedule-slot-not-found"
            },
            new Object[] {
              CowatchScheduleException.slotNotOperator(),
              HttpStatus.CONFLICT,
              "cowatch-schedule-slot-not-operator"
            },
            new Object[] {
              CowatchScheduleException.slotOpened(),
              HttpStatus.CONFLICT,
              "cowatch-schedule-slot-opened"
            });
    for (Object[] row : cancelCases) {
      reset(scheduleService);
      willThrow((CowatchScheduleException) row[0]).given(scheduleService).cancel(any());
      assertThat(delete(SLOT.toString()))
          .as((String) row[2])
          .hasStatus((HttpStatus) row[1])
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(row[2]);
    }
  }

  @Test
  @DisplayName("DB 실패(연결 끊김·권한 거부·JPA 예외)는 세 경로 모두 503 upstream-unavailable, detail 은 예외 클래스 이름만")
  void databaseFailuresAre503() {
    List<Supplier<RuntimeException>> failures =
        List.of(
            () -> new CannotCreateTransactionException("yris_cowatch 연결 끊김"),
            () -> new DataAccessResourceFailureException("yris_cowatch 연결 끊김"),
            () ->
                new InvalidDataAccessResourceUsageException(
                    "ERROR: permission denied for table schedule_slot"),
            () -> new PersistenceException("JPA"));
    for (Supplier<RuntimeException> failure : failures) {
      reset(scheduleService);
      RuntimeException weekFailure = failure.get();
      willThrow(weekFailure).given(scheduleService).week();
      assertUnavailable(get(), weekFailure);

      RuntimeException createFailure = failure.get();
      willThrow(createFailure).given(scheduleService).create(any());
      assertUnavailable(post(MediaType.APPLICATION_JSON, BODY), createFailure);

      RuntimeException cancelFailure = failure.get();
      willThrow(cancelFailure).given(scheduleService).cancel(any());
      assertUnavailable(delete(SLOT.toString()), cancelFailure);
    }
  }

  private static void assertUnavailable(MvcTestResult result, RuntimeException failure) {
    String what = failure.getClass().getSimpleName();
    assertThat(result)
        .as(what)
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("upstream-unavailable");
    assertThat(result)
        .as(what)
        .bodyJson()
        .extractingPath("$.detail")
        .isEqualTo("upstream unavailable: " + what);
  }
}
