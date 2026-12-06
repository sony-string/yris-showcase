package com.yris.core.event.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.event.dto.interdomain.command.DeleteEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportEventCommentCommand;
import com.yris.core.event.dto.interdomain.query.EventCommentListQuery;
import com.yris.core.event.dto.interdomain.result.EventCommentPageResult;
import com.yris.core.event.dto.interdomain.result.EventCommentReportResult;
import com.yris.core.event.dto.interdomain.result.EventCommentResult;
import com.yris.core.event.dto.interdomain.result.EventCommentResult.AuthorType;
import com.yris.core.event.dto.interdomain.result.EventGameResult;
import com.yris.core.event.exception.EventCommentNotFoundException;
import com.yris.core.event.service.EventCommentService;
import com.yris.core.progress.AuthenticatedRequestConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이벤트 댓글의 웹 경계 — 주소의 이벤트 키 전달, 형식 검증, 회원·비회원 가르기, 응답 모양.
 *
 * <p>방문자 번호는 슬라이스에 필터가 없어 요청 속성으로 직접 싣는다. 실제 필터를 거친 경로는 통합 테스트가 본다. 댓글을 받는 이벤트인지는 서비스가 보므로, 여기서는
 * 서비스가 낸 404 가 그대로 나가는지만 본다.
 */
@WebMvcTest(EventCommentController.class)
@Import(AuthenticatedRequestConfig.class)
class EventCommentControllerTest {

  private static final String EVENT = "hero-rank";
  private static final String PATH = "/v1/events/hero-rank/comments";
  private static final UUID VISITOR = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
  private static final Instant CREATED_AT = Instant.parse("2026-11-03T12:34:56Z");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private EventCommentService eventCommentService;

  @Nested
  @DisplayName("목록")
  class ListComments {

    @Test
    @DisplayName("커서·개수 없이 오면 그 이벤트의 첫 쪽 20개를 묻고, 응답의 다음 커서는 문자열이다")
    void defaultsToFirstPageOfTwenty() {
      given(eventCommentService.list(any()))
          .willReturn(
              new EventCommentPageResult(
                  List.of(
                      new EventCommentResult(
                          123L,
                          AuthorType.MEMBER,
                          "사이타마팬",
                          "000123",
                          "S급 갑니다",
                          CREATED_AT,
                          true,
                          new EventGameResult("exam", "823")),
                      new EventCommentResult(
                          122L,
                          AuthorType.GUEST,
                          "지나가던",
                          null,
                          "<b>C급</b>",
                          CREATED_AT,
                          false,
                          null)),
                  122L));

      MvcTestResult result = mvc.get().uri(PATH).header(HEADER, String.valueOf(USER_ID)).exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nextCursor").isEqualTo("122");
      assertThat(result).bodyJson().extractingPath("$.items[0].id").isEqualTo(123);
      assertThat(result).bodyJson().extractingPath("$.items[0].authorType").isEqualTo("MEMBER");
      assertThat(result).bodyJson().extractingPath("$.items[0].authorName").isEqualTo("사이타마팬");
      assertThat(result).bodyJson().extractingPath("$.items[0].authorCode").isEqualTo("000123");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].createdAt")
          .isEqualTo("2026-11-03T12:34:56Z");
      assertThat(result).bodyJson().extractingPath("$.items[0].mine").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.items[0].result.game").isEqualTo("exam");
      assertThat(result).bodyJson().extractingPath("$.items[0].result.code").isEqualTo("823");
      assertThat(result).bodyJson().extractingPath("$.items[1].authorType").isEqualTo("GUEST");
      assertThat(result).bodyJson().extractingPath("$.items[1].authorCode").isNull();
      // 본문은 받은 글자 그대로다 — 이스케이프는 화면 몫이다.
      assertThat(result).bodyJson().extractingPath("$.items[1].content").isEqualTo("<b>C급</b>");
      assertThat(result).bodyJson().extractingPath("$.items[1].result").isNull();
      then(eventCommentService).should().list(new EventCommentListQuery(EVENT, null, 20, USER_ID));
    }

    @Test
    @DisplayName("빈 커서는 첫 쪽이고, 비회원이면 보는 사람이 없다. 더 없으면 다음 커서는 null 이다")
    void treatsEmptyCursorAsFirstPage() {
      given(eventCommentService.list(any()))
          .willReturn(new EventCommentPageResult(List.of(), null));

      MvcTestResult result =
          mvc.get().uri(PATH).param("cursor", "").param("limit", "50").exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nextCursor").isNull();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
      then(eventCommentService).should().list(new EventCommentListQuery(EVENT, null, 50, null));
    }

    @Test
    @DisplayName("커서를 번호로, 주소의 이벤트 키를 그대로 넘긴다")
    void passesCursorAndEventKey() {
      given(eventCommentService.list(any()))
          .willReturn(new EventCommentPageResult(List.of(), null));

      assertThat(mvc.get().uri(PATH).param("cursor", "122").param("limit", "5")).hasStatusOk();

      then(eventCommentService).should().list(new EventCommentListQuery(EVENT, 122L, 5, null));
    }

    @Test
    @DisplayName("숫자가 아니거나 0 이하인 커서, 1~50 밖의 개수는 400 invalid-request 다")
    void rejectsMalformedParameters() {
      assertBadRequest(mvc.get().uri(PATH).param("cursor", "abc").exchange());
      assertBadRequest(mvc.get().uri(PATH).param("cursor", "0").exchange());
      assertBadRequest(mvc.get().uri(PATH).param("cursor", "-1").exchange());
      assertBadRequest(mvc.get().uri(PATH).param("limit", "0").exchange());
      assertBadRequest(mvc.get().uri(PATH).param("limit", "51").exchange());
      assertBadRequest(mvc.get().uri(PATH).param("limit", "many").exchange());
      then(eventCommentService).should(never()).list(any());
    }

    @Test
    @DisplayName("서비스가 댓글을 받는 이벤트가 아니라고 하면 404 다")
    void unknownEventIsNotFound() {
      given(eventCommentService.list(any()))
          .willThrow(new ResourceNotFoundException("댓글을 받는 이벤트가 아니다: eventKey=nope"));

      MvcTestResult result = mvc.get().uri("/v1/events/nope/comments").exchange();

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
      then(eventCommentService).should().list(new EventCommentListQuery("nope", null, 20, null));
    }
  }

  @Nested
  @DisplayName("쓰기")
  class Post {

    @Test
    @DisplayName("비회원은 방문자 번호와 앞뒤 공백을 뺀 이름·본문으로 쓴다")
    void postsAsGuest() {
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.GUEST, "지나가던", null, "C급", CREATED_AT, false, null));

      MvcTestResult result =
          post(null, "{\"content\":\"  C급 \\n\",\"guestName\":\" 지나가던 \"}").exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.authorName").isEqualTo("지나가던");
      assertThat(result).bodyJson().extractingPath("$.mine").isEqualTo(false);
      then(eventCommentService)
          .should()
          .post(PostEventCommentCommand.byGuest(EVENT, VISITOR, "지나가던", "C급", null));
    }

    @Test
    @DisplayName("회원은 이름 칸을 무시한다 — 형식에 안 맞는 이름이 와도 400 이 아니다")
    void ignoresGuestNameForMember() {
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.MEMBER, "사이타마팬", "000123", "S급", CREATED_AT, true, null));

      MvcTestResult result = post(USER_ID, "{\"content\":\"S급\",\"guestName\":\"a\"}").exchange();

      assertThat(result).hasStatusOk();
      then(eventCommentService)
          .should()
          .post(PostEventCommentCommand.byMember(EVENT, USER_ID, "S급", null));
    }

    @Test
    @DisplayName("본문은 공백을 뺀 뒤 300자까지 받는다")
    void acceptsThreeHundredCharacters() {
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.MEMBER, "a", "000001", "x", CREATED_AT, true, null));

      assertThat(post(USER_ID, body(" " + "가".repeat(300) + " ", null))).hasStatusOk();
    }

    @Test
    @DisplayName("비어 있거나 공백뿐이거나 300자를 넘는 본문은 400 invalid-request 다")
    void rejectsInvalidContent() {
      assertBadRequest(post(USER_ID, "{\"guestName\":\"지나가던\"}").exchange());
      assertBadRequest(post(USER_ID, body("   ", null)).exchange());
      assertBadRequest(post(USER_ID, body("가".repeat(301), null)).exchange());
      assertBadRequest(post(null, body("　", "지나가던")).exchange());
      then(eventCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("비회원 이름이 없거나 공백을 뺀 뒤 2~12자가 아니면 400 invalid-request 다")
    void rejectsInvalidGuestName() {
      assertBadRequest(post(null, body("C급", null)).exchange());
      assertBadRequest(post(null, body("C급", "  가  ")).exchange());
      assertBadRequest(post(null, body("C급", "가".repeat(13))).exchange());
      then(eventCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("비회원 이름은 공백을 뺀 뒤 2자·12자 경계를 받는다")
    void acceptsGuestNameBounds() {
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.GUEST, "가나", null, "C급", CREATED_AT, false, null));

      assertThat(post(null, body("C급", " 가나 "))).hasStatusOk();
      assertThat(post(null, body("C급", "가".repeat(12)))).hasStatusOk();
    }

    @Test
    @DisplayName("게임 결과를 실으면 게임·코드 그대로 넘기고 응답에도 싣는다")
    void postsWithGameResult() {
      EventGameResult exam = new EventGameResult("exam", "823");
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.GUEST, "지나가던", null, "C급", CREATED_AT, false, exam));

      MvcTestResult result =
          post(
                  null,
                  "{\"content\":\"C급\",\"guestName\":\"지나가던\","
                      + "\"result\":{\"game\":\"exam\",\"code\":\"823\"}}")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.result.game").isEqualTo("exam");
      assertThat(result).bodyJson().extractingPath("$.result.code").isEqualTo("823");
      then(eventCommentService)
          .should()
          .post(PostEventCommentCommand.byGuest(EVENT, VISITOR, "지나가던", "C급", exam));
    }

    @Test
    @DisplayName("회원도 게임 결과를 함께 쓴다")
    void postsMemberWithGameResult() {
      EventGameResult exam = new EventGameResult("exam", "1000");
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.MEMBER, "사이타마팬", "000123", "S급", CREATED_AT, true, exam));

      MvcTestResult result =
          post(USER_ID, "{\"content\":\"S급\",\"result\":{\"game\":\"exam\",\"code\":\"1000\"}}")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.result.code").isEqualTo("1000");
      then(eventCommentService)
          .should()
          .post(PostEventCommentCommand.byMember(EVENT, USER_ID, "S급", exam));
    }

    @Test
    @DisplayName("게임 이름은 영문 소문자로 시작하는 소문자·숫자·하이픈 1~16자, 결과 코드는 영문·숫자·점·하이픈 1~64자를 받는다")
    void acceptsGameResultFormatBounds() {
      given(eventCommentService.post(any()))
          .willReturn(
              new EventCommentResult(
                  1L, AuthorType.MEMBER, "a", "000001", "x", CREATED_AT, true, null));

      assertThat(post(USER_ID, withResult("\"e\"", "\"0\""))).hasStatusOk();
      assertThat(post(USER_ID, withResult("\"rank-2\"", "\"A.b-9\""))).hasStatusOk();
      assertThat(post(USER_ID, withResult("\"" + "a".repeat(16) + "\"", "\"823\""))).hasStatusOk();
      assertThat(post(USER_ID, withResult("\"exam\"", "\"" + "a".repeat(64) + "\""))).hasStatusOk();
    }

    @Test
    @DisplayName("형식이 아닌 게임 이름(빈 값·대문자·숫자나 하이픈 시작·17자)은 400 invalid-request 다")
    void rejectsInvalidGameName() {
      assertBadRequest(post(USER_ID, withResult("null", "\"823\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"\"", "\"823\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"EXAM\"", "\"823\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"1exam\"", "\"823\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"-exam\"", "\"823\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"ex_am\"", "\"823\"")).exchange());
      assertBadRequest(
          post(USER_ID, withResult("\"" + "a".repeat(17) + "\"", "\"823\"")).exchange());
      then(eventCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("형식이 아닌 결과 코드(없음·빈 값·영문·숫자·점·하이픈 밖의 글자·65자)는 400 invalid-request 다")
    void rejectsInvalidResultCode() {
      assertBadRequest(post(USER_ID, withResult("\"exam\"", "null")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"exam\"", "\"\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"exam\"", "\"82 3\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"exam\"", "\"8_23\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"exam\"", "\"<b>\"")).exchange());
      assertBadRequest(
          post(USER_ID, withResult("\"exam\"", "\"" + "a".repeat(65) + "\"")).exchange());
      then(eventCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("Bearer 를 실었는데 인증이 안 됐으면 비회원으로 떨어뜨리지 않고 401 unauthenticated 다")
    void rejectsStaleBearer() {
      MvcTestResult result =
          post(null, body("C급", "지나가던"))
              .header(HttpHeaders.AUTHORIZATION, "Bearer expired")
              .exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("unauthenticated");
      then(eventCommentService).should(never()).post(any());
    }
  }

  @Nested
  @DisplayName("지우기")
  class Delete {

    @Test
    @DisplayName("회원이면 그 이벤트의 댓글로 지우고 지운 번호를 준다")
    void deletesOwnComment() {
      MvcTestResult result =
          mvc.delete().uri(PATH + "/{id}", 42L).header(HEADER, String.valueOf(USER_ID)).exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(42);
      then(eventCommentService).should().delete(new DeleteEventCommentCommand(EVENT, 42L, USER_ID));
    }

    @Test
    @DisplayName("서비스가 그 이벤트의 댓글이 아니라고 하면 404 event-comment-not-found 다")
    void otherEventCommentIsNotFound() {
      willThrow(new EventCommentNotFoundException()).given(eventCommentService).delete(any());

      MvcTestResult result =
          mvc.delete().uri(PATH + "/{id}", 42L).header(HEADER, String.valueOf(USER_ID)).exchange();

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("event-comment-not-found");
    }

    @Test
    @DisplayName("인증 없이 오면 401 unauthenticated 다")
    void requiresAuthentication() {
      MvcTestResult result = mvc.delete().uri(PATH + "/{id}", 42L).exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("unauthenticated");
      then(eventCommentService).should(never()).delete(any());
    }
  }

  @Nested
  @DisplayName("신고")
  class Report {

    @Test
    @DisplayName("비회원 신고자는 방문자 번호다")
    void reportsAsGuest() {
      given(eventCommentService.report(any())).willReturn(new EventCommentReportResult(false));

      MvcTestResult result =
          mvc.post()
              .uri(PATH + "/{id}/reports", 42L)
              .requestAttr(YrisHeaders.VISITOR_ID_ATTRIBUTE, VISITOR)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.hidden").isEqualTo(false);
      then(eventCommentService)
          .should()
          .report(ReportEventCommentCommand.byGuest(EVENT, 42L, VISITOR));
    }

    @Test
    @DisplayName("회원 신고자는 계정 번호다")
    void reportsAsMember() {
      given(eventCommentService.report(any())).willReturn(new EventCommentReportResult(true));

      MvcTestResult result =
          mvc.post()
              .uri(PATH + "/{id}/reports", 42L)
              .header(HEADER, String.valueOf(USER_ID))
              .requestAttr(YrisHeaders.VISITOR_ID_ATTRIBUTE, VISITOR)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.hidden").isEqualTo(true);
      then(eventCommentService)
          .should()
          .report(ReportEventCommentCommand.byMember(EVENT, 42L, USER_ID));
    }

    @Test
    @DisplayName("Bearer 를 실었는데 인증이 안 됐으면 방문자 번호로 세지 않고 401 이다")
    void rejectsStaleBearer() {
      MvcTestResult result =
          mvc.post()
              .uri(PATH + "/{id}/reports", 42L)
              .header(HttpHeaders.AUTHORIZATION, "Bearer expired")
              .requestAttr(YrisHeaders.VISITOR_ID_ATTRIBUTE, VISITOR)
              .exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      then(eventCommentService).should(never()).report(any());
    }
  }

  private MockMvcRequestBuilder post(Long userId, String body) {
    MockMvcRequestBuilder request =
        mvc.post()
            .uri(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)
            .requestAttr(YrisHeaders.VISITOR_ID_ATTRIBUTE, VISITOR);
    return userId == null ? request : request.header(HEADER, String.valueOf(userId));
  }

  private static String body(String content, String guestName) {
    return "{\"content\":%s,\"guestName\":%s}".formatted(quoted(content), quoted(guestName));
  }

  /** 회원 본문 「C급」에 게임 결과를 싣는다 — 게임·코드는 JSON 값 그대로(따옴표·null 포함) 받는다. */
  private static String withResult(String gameJson, String codeJson) {
    return "{\"content\":\"C급\",\"result\":{\"game\":%s,\"code\":%s}}"
        .formatted(gameJson, codeJson);
  }

  private static String quoted(String value) {
    return value == null ? "null" : "\"" + value + "\"";
  }

  private static void assertBadRequest(MvcTestResult result) {
    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
  }
}
