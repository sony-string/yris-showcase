package com.yris.admin.activity.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.activity.dto.interdomain.query.CommandActivityQuery;
import com.yris.admin.activity.dto.interdomain.result.CommandActivityPageResult;
import com.yris.admin.activity.dto.interdomain.result.TransitionActivityPageResult;
import com.yris.admin.activity.exception.ActivityException;
import com.yris.admin.activity.service.ActivityService;
import com.yris.admin.activity.service.RevealActivityReader;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 명령 기록의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가고, {@code jsonb} 세 칸이 문자열이 아니라 객체로 실리는가</strong>.
 *
 * <p>판정은 목으로 가리지 않는다. 여기서 보는 것은 판정이 나른 값의 직렬화이고, 판정 자체는 통합 테스트가 실제 계약 뷰 위에서 본다.
 *
 * <p>파라미터가 <strong>손대지 않은 채</strong> service까지 가는지도 함께 본다 — 컨트롤러가 문자열을 미리 해석하면 형식 위반의 거절 사유가 카탈로그 밖
 * 문면으로 덮인다.
 */
@WebMvcTest(ActivityController.class)
@Import(AdminSessionTestSupport.class)
class ActivityControllerTest {

  private static final String COMMANDS = "/v1/anime/21/activities/commands";
  private static final String TRANSITIONS = "/v1/anime/21/activities/transitions";
  private static final UUID COMMAND_ID = UUID.fromString("abc0a5ed-60ec-48e8-aa94-c95c8dc6ee17");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private ActivityService activityService;

  @MockitoBean private RevealActivityReader revealActivityReader;

  @Nested
  @DisplayName("직렬화")
  class Serialization {

    /** 케이스 3의 응답 형태 — 16컬럼 원값과 라벨, JSONB 칸은 객체(문자열 아님). */
    @Test
    @DisplayName("행 값·페이징 메타·요약이 계약 필드 이름으로 실리고 JSONB 칸은 객체다")
    void serializesRowsWithRawJson() {
      given(activityService.commands(any()))
          .willReturn(
              new CommandActivityPageResult(
                  List.of(
                      new CommandActivityPageResult.Row(
                          COMMAND_ID,
                          21L,
                          "glossary_correct",
                          "{\"lang\": \"ko\", \"entity_id\": \"21:term:marines\"}",
                          "{\"display_ko\": \"해군\"}",
                          "{\"display_ko\": \"해병대\", \"match_stage\": \"semantic\"}",
                          null,
                          "표기 통일 — 자막 표기와 위키 표기가 갈림",
                          "김민우",
                          Instant.parse("2026-08-06T02:20:00Z"),
                          false,
                          null,
                          null,
                          null,
                          null,
                          "open",
                          "표기 교정 · Marines")),
                  1,
                  20,
                  47,
                  new CommandActivityPageResult.Summary(47, 3, 2)));

      assertThat(get(COMMANDS))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"page": {"items": [{"commandId": "abc0a5ed-60ec-48e8-aa94-c95c8dc6ee17",
                                   "animeId": 21, "commandType": "glossary_correct",
                                   "targetKey": {"lang": "ko", "entity_id": "21:term:marines"},
                                   "correction": {"display_ko": "해군"},
                                   "prior": {"display_ko": "해병대", "match_stage": "semantic"},
                                   "instruction": null,
                                   "reason": "표기 통일 — 자막 표기와 위키 표기가 갈림",
                                   "actorName": "김민우", "createdAt": "2026-08-06T02:20:00Z",
                                   "fulfilled": false, "fulfilledAt": null, "canceledAt": null,
                                   "canceledBy": null, "cancelReason": null,
                                   "activityState": "open",
                                   "targetLabel": "표기 교정 · Marines"}],
                        "page": 1, "size": 20, "totalCount": 47},
               "summary": {"totalCount": 47, "openCount": 3, "canceledCount": 2}}
              """);
    }

    @Test
    @DisplayName("범위 밖 페이지도 200이고 빈 목록에 실제 건수를 싣는다")
    void serializesEmptyPage() {
      given(activityService.commands(any()))
          .willReturn(
              new CommandActivityPageResult(
                  List.of(), 9, 20, 47, new CommandActivityPageResult.Summary(47, 3, 2)));

      assertThat(get(COMMANDS + "?page=9"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"page": {"items": [], "page": 9, "size": 20, "totalCount": 47},
               "summary": {"totalCount": 47, "openCount": 3, "canceledCount": 2}}
              """);
    }

    @Test
    @DisplayName("쿼리 파라미터 여섯이 해석 없이 그대로 넘어간다")
    void passesRawParameters() {
      given(activityService.commands(any()))
          .willReturn(
              new CommandActivityPageResult(
                  List.of(), 1, 20, 0, new CommandActivityPageResult.Summary(0, 0, 0)));

      assertThat(
              mvc.get()
                  .uri(COMMANDS)
                  .param("group", "glossary")
                  .param("actor", "  민우 ")
                  .param("from", "2026-08-01T00:00:00Z")
                  .param("to", "not-a-time")
                  .param("page", "abc")
                  .param("size", "50")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<CommandActivityQuery> captor =
          ArgumentCaptor.forClass(CommandActivityQuery.class);
      then(activityService).should().commands(captor.capture());
      assertThat(captor.getValue())
          .isEqualTo(
              new CommandActivityQuery(
                  21L, "glossary", "  민우 ", "2026-08-01T00:00:00Z", "not-a-time", "abc", "50"));
    }
  }

  @Nested
  @DisplayName("거절 응답")
  class Rejections {

    /** 슬러그가 곧 화면의 분기 기준이다 — 형태가 흔들리면 사유 표시가 통째로 사라진다. */
    @Test
    @DisplayName("파라미터 위반은 400 invalid-request를 RFC 9457 형태로 낸다")
    void reportsInvalidRequest() {
      willThrow(ActivityException.invalidRequest("group must be one of the command groups"))
          .given(activityService)
          .commands(any());

      assertThat(get(COMMANDS + "?group=foo"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "invalid-request", "title": "Bad Request", "status": 400,
               "detail": "group must be one of the command groups"}
              """);
    }

    @Test
    @DisplayName("작품 부재는 404 not-found다")
    void reportsNotFound() {
      willThrow(ActivityException.notFound("anime 21 is not on the registration surface"))
          .given(activityService)
          .commands(any());

      assertThat(get(COMMANDS))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"not-found\"}");
    }

    /** 케이스 16 — 장애는 거부와 갈린다. 한 슬러그로 뭉치면 어드민이 원인을 모른 채 무한 재시도한다. */
    @Test
    @DisplayName("계약 장애는 503 upstream-unavailable이다")
    void reportsUpstreamFailure() {
      willThrow(ActivityException.upstreamUnavailable("connection refused"))
          .given(activityService)
          .commands(any());

      assertThat(get(COMMANDS))
          .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"upstream-unavailable\"}");
    }

    /** 경로 변수 형식 오류는 프레임워크 몫이고 슬러그는 invalid-request로 덮인다(ARCH §5). */
    @Test
    @DisplayName("비정수 작품 식별자는 400 invalid-request이고 service를 부르지 않는다")
    void rejectsNonIntegerAnimeId() {
      assertThat(get("/v1/anime/abc/activities/commands"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"invalid-request\"}");
      then(activityService).shouldHaveNoInteractions();
    }

    /** 케이스 16 — 인증 없는 호출은 인터셉터가 막는다. 계약까지 가지 않는다. */
    @Test
    @DisplayName("세션이 없으면 401이고 service를 부르지 않는다")
    void rejectsUnauthenticated() {
      assertThat(mvc.get().uri(COMMANDS).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
      then(activityService).shouldHaveNoInteractions();
    }
  }

  @Nested
  @DisplayName("상태 전이")
  class Transitions {

    /** 케이스 2의 응답 형태 — 12컬럼 원값, 첫 상태·사유의 null 그대로. 서버가 더하는 필드는 없다. */
    @Test
    @DisplayName("전이 행 12컬럼·페이징 메타·요약이 계약 필드 이름으로 실린다")
    void serializesTransitionRows() {
      given(activityService.transitions(any()))
          .willReturn(
              new TransitionActivityPageResult(
                  List.of(
                      new TransitionActivityPageResult.Row(
                          370L,
                          21L,
                          3,
                          "ko",
                          "deduction-board",
                          3,
                          null,
                          "draft",
                          "pipeline",
                          "rematerialize",
                          null,
                          Instant.parse("2026-08-06T02:20:00Z"))),
                  1,
                  20,
                  312,
                  new TransitionActivityPageResult.Summary(312)));

      assertThat(get(TRANSITIONS))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"page": {"items": [{"transitionId": 370, "animeId": 21, "boundaryN": 3,
                                   "lang": "ko", "blockType": "deduction-board", "version": 3,
                                   "fromStatus": null, "toStatus": "draft",
                                   "actor": "pipeline", "cause": "rematerialize",
                                   "reason": null, "occurredAt": "2026-08-06T02:20:00Z"}],
                        "page": 1, "size": 20, "totalCount": 312},
               "summary": {"totalCount": 312}}
              """);
    }

    /** 케이스 5 — 갈래 슬러그 위반은 명령 기록과 같은 400 invalid-request다. */
    @Test
    @DisplayName("파라미터 위반은 400 invalid-request다")
    void reportsInvalidRequest() {
      willThrow(ActivityException.invalidRequest("group must be one of the transition groups"))
          .given(activityService)
          .transitions(any());

      assertThat(get(TRANSITIONS + "?group=foo"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "invalid-request", "status": 400,
               "detail": "group must be one of the transition groups"}
              """);
    }

    /** 케이스 9 세션 갈래. */
    @Test
    @DisplayName("세션이 없으면 401이고 service를 부르지 않는다")
    void rejectsUnauthenticated() {
      assertThat(mvc.get().uri(TRANSITIONS).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
      then(activityService).shouldHaveNoInteractions();
    }
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(authenticatedSession()).exchange();
  }
}
