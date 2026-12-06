package com.yris.core.event.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.core.common.web.YrisHeaders;
import com.yris.core.event.dto.interdomain.command.DeleteKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.query.KurumiCommentListQuery;
import com.yris.core.event.dto.interdomain.result.KurumiCommentPageResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentReportResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentResult.AuthorType;
import com.yris.core.event.dto.interdomain.result.KurumiGameResult;
import com.yris.core.event.dto.interdomain.result.KurumiGameResult.Game;
import com.yris.core.event.service.KurumiCommentService;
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
 * 쿠루미 이벤트 댓글의 웹 경계 — 형식 검증, 회원·비회원 가르기, 응답 모양.
 *
 * <p>방문자 번호는 슬라이스에 필터가 없어 요청 속성으로 직접 싣는다. 실제 필터를 거친 경로는 통합 테스트가 본다.
 */
@WebMvcTest(KurumiCommentController.class)
@Import(AuthenticatedRequestConfig.class)
class KurumiCommentControllerTest {

  private static final String PATH = "/v1/events/kurumi/comments";
  private static final UUID VISITOR = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
  private static final Instant CREATED_AT = Instant.parse("2026-10-28T12:34:56Z");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private KurumiCommentService kurumiCommentService;

  @Nested
  @DisplayName("목록")
  class ListComments {

    @Test
    @DisplayName("커서·개수 없이 오면 첫 쪽 20개를 묻고, 응답의 다음 커서는 문자열이다")
    void defaultsToFirstPageOfTwenty() {
      given(kurumiCommentService.list(any()))
          .willReturn(
              new KurumiCommentPageResult(
                  List.of(
                      new KurumiCommentResult(
                          123L,
                          AuthorType.MEMBER,
                          "쿠루미팬",
                          "000123",
                          "손절은 빠를수록 좋아",
                          CREATED_AT,
                          true,
                          new KurumiGameResult(Game.TRADE, "r.1000.172.21040000.nfpGod")),
                      new KurumiCommentResult(
                          122L,
                          AuthorType.GUEST,
                          "지나가던",
                          null,
                          "<b>존버</b>",
                          CREATED_AT,
                          false,
                          null)),
                  122L));

      MvcTestResult result = mvc.get().uri(PATH).header(HEADER, String.valueOf(USER_ID)).exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nextCursor").isEqualTo("122");
      assertThat(result).bodyJson().extractingPath("$.items[0].id").isEqualTo(123);
      assertThat(result).bodyJson().extractingPath("$.items[0].authorType").isEqualTo("MEMBER");
      assertThat(result).bodyJson().extractingPath("$.items[0].authorCode").isEqualTo("000123");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].createdAt")
          .isEqualTo("2026-10-28T12:34:56Z");
      assertThat(result).bodyJson().extractingPath("$.items[0].mine").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.items[0].result.game").isEqualTo("TRADE");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].result.code")
          .isEqualTo("r.1000.172.21040000.nfpGod");
      assertThat(result).bodyJson().extractingPath("$.items[1].authorType").isEqualTo("GUEST");
      assertThat(result).bodyJson().extractingPath("$.items[1].authorCode").isNull();
      // 본문은 받은 글자 그대로다 — 이스케이프는 화면 몫이다.
      assertThat(result).bodyJson().extractingPath("$.items[1].content").isEqualTo("<b>존버</b>");
      assertThat(result).bodyJson().extractingPath("$.items[1].result").isNull();
      then(kurumiCommentService).should().list(new KurumiCommentListQuery(null, 20, USER_ID));
    }

    @Test
    @DisplayName("빈 커서는 첫 쪽이고, 비회원이면 보는 사람이 없다. 더 없으면 다음 커서는 null 이다")
    void treatsEmptyCursorAsFirstPage() {
      given(kurumiCommentService.list(any()))
          .willReturn(new KurumiCommentPageResult(List.of(), null));

      MvcTestResult result =
          mvc.get().uri(PATH).param("cursor", "").param("limit", "50").exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.nextCursor").isNull();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
      then(kurumiCommentService).should().list(new KurumiCommentListQuery(null, 50, null));
    }

    @Test
    @DisplayName("커서를 번호로 넘긴다")
    void passesCursor() {
      given(kurumiCommentService.list(any()))
          .willReturn(new KurumiCommentPageResult(List.of(), null));

      assertThat(mvc.get().uri(PATH).param("cursor", "122").param("limit", "5")).hasStatusOk();

      then(kurumiCommentService).should().list(new KurumiCommentListQuery(122L, 5, null));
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
      then(kurumiCommentService).should(never()).list(any());
    }
  }

  @Nested
  @DisplayName("쓰기")
  class Post {

    @Test
    @DisplayName("비회원은 방문자 번호와 앞뒤 공백을 뺀 이름·본문으로 쓴다")
    void postsAsGuest() {
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
                  1L, AuthorType.GUEST, "지나가던", null, "존버", CREATED_AT, false, null));

      MvcTestResult result =
          post(null, "{\"content\":\"  존버 \\n\",\"guestName\":\" 지나가던 \"}").exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.authorName").isEqualTo("지나가던");
      assertThat(result).bodyJson().extractingPath("$.mine").isEqualTo(false);
      then(kurumiCommentService)
          .should()
          .post(PostKurumiCommentCommand.byGuest(VISITOR, "지나가던", "존버", null));
    }

    @Test
    @DisplayName("회원은 이름 칸을 무시한다 — 형식에 안 맞는 이름이 와도 400 이 아니다")
    void ignoresGuestNameForMember() {
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
                  1L, AuthorType.MEMBER, "쿠루미팬", "000123", "손절", CREATED_AT, true, null));

      MvcTestResult result = post(USER_ID, "{\"content\":\"손절\",\"guestName\":\"a\"}").exchange();

      assertThat(result).hasStatusOk();
      then(kurumiCommentService)
          .should()
          .post(PostKurumiCommentCommand.byMember(USER_ID, "손절", null));
    }

    @Test
    @DisplayName("본문은 공백을 뺀 뒤 300자까지 받는다")
    void acceptsThreeHundredCharacters() {
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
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
      then(kurumiCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("비회원 이름이 없거나 공백을 뺀 뒤 2~12자가 아니면 400 invalid-request 다")
    void rejectsInvalidGuestName() {
      assertBadRequest(post(null, body("존버", null)).exchange());
      assertBadRequest(post(null, body("존버", "  가  ")).exchange());
      assertBadRequest(post(null, body("존버", "가".repeat(13))).exchange());
      then(kurumiCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("비회원 이름은 공백을 뺀 뒤 2자·12자 경계를 받는다")
    void acceptsGuestNameBounds() {
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
                  1L, AuthorType.GUEST, "가나", null, "존버", CREATED_AT, false, null));

      assertThat(post(null, body("존버", " 가나 "))).hasStatusOk();
      assertThat(post(null, body("존버", "가".repeat(12)))).hasStatusOk();
    }

    @Test
    @DisplayName("게임 결과를 실으면 게임·코드 그대로 넘기고 응답에도 싣는다")
    void postsWithGameResult() {
      KurumiGameResult trade = new KurumiGameResult(Game.TRADE, "l.1000.8.412000.speedrun");
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
                  1L, AuthorType.GUEST, "지나가던", null, "존버", CREATED_AT, false, trade));

      MvcTestResult result =
          post(
                  null,
                  "{\"content\":\"존버\",\"guestName\":\"지나가던\","
                      + "\"result\":{\"game\":\"TRADE\",\"code\":\"l.1000.8.412000.speedrun\"}}")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.result.game").isEqualTo("TRADE");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.result.code")
          .isEqualTo("l.1000.8.412000.speedrun");
      then(kurumiCommentService)
          .should()
          .post(PostKurumiCommentCommand.byGuest(VISITOR, "지나가던", "존버", trade));
    }

    @Test
    @DisplayName("회원도 게임 결과를 함께 쓴다")
    void postsMemberWithGameResult() {
      KurumiGameResult quiz = new KurumiGameResult(Game.QUIZ, "mochiko");
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
                  1L, AuthorType.MEMBER, "쿠루미팬", "000123", "손절", CREATED_AT, true, quiz));

      MvcTestResult result =
          post(USER_ID, "{\"content\":\"손절\",\"result\":{\"game\":\"QUIZ\",\"code\":\"mochiko\"}}")
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.result.game").isEqualTo("QUIZ");
      then(kurumiCommentService)
          .should()
          .post(PostKurumiCommentCommand.byMember(USER_ID, "손절", quiz));
    }

    @Test
    @DisplayName("모르는 게임, 빈 게임, 코드 없음, 영문·숫자·점 밖의 글자나 64자를 넘는 코드는 400 invalid-request 다")
    void rejectsInvalidGameResult() {
      assertBadRequest(post(USER_ID, withResult("\"SLOT\"", "\"x\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"trade\"", "\"x\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("null", "\"x\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"QUIZ\"", "null")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"QUIZ\"", "\"\"")).exchange());
      assertBadRequest(post(USER_ID, withResult("\"QUIZ\"", "\"<b>\"")).exchange());
      assertBadRequest(
          post(USER_ID, withResult("\"QUIZ\"", "\"" + "a".repeat(65) + "\"")).exchange());
      then(kurumiCommentService).should(never()).post(any());
    }

    @Test
    @DisplayName("결과 코드는 64자까지 받는다")
    void acceptsSixtyFourCharacterCode() {
      given(kurumiCommentService.post(any()))
          .willReturn(
              new KurumiCommentResult(
                  1L, AuthorType.MEMBER, "a", "000001", "x", CREATED_AT, true, null));

      assertThat(post(USER_ID, withResult("\"QUIZ\"", "\"" + "a".repeat(64) + "\""))).hasStatusOk();
    }

    @Test
    @DisplayName("Bearer 를 실었는데 인증이 안 됐으면 비회원으로 떨어뜨리지 않고 401 unauthenticated 다")
    void rejectsStaleBearer() {
      MvcTestResult result =
          post(null, body("존버", "지나가던"))
              .header(HttpHeaders.AUTHORIZATION, "Bearer expired")
              .exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("unauthenticated");
      then(kurumiCommentService).should(never()).post(any());
    }
  }

  @Nested
  @DisplayName("지우기")
  class Delete {

    @Test
    @DisplayName("회원이면 지우고 지운 번호를 준다")
    void deletesOwnComment() {
      MvcTestResult result =
          mvc.delete().uri(PATH + "/{id}", 42L).header(HEADER, String.valueOf(USER_ID)).exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(42);
      then(kurumiCommentService).should().delete(new DeleteKurumiCommentCommand(42L, USER_ID));
    }

    @Test
    @DisplayName("인증 없이 오면 401 unauthenticated 다")
    void requiresAuthentication() {
      MvcTestResult result = mvc.delete().uri(PATH + "/{id}", 42L).exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("unauthenticated");
      then(kurumiCommentService).should(never()).delete(any());
    }
  }

  @Nested
  @DisplayName("신고")
  class Report {

    @Test
    @DisplayName("비회원 신고자는 방문자 번호다")
    void reportsAsGuest() {
      given(kurumiCommentService.report(any())).willReturn(new KurumiCommentReportResult(false));

      MvcTestResult result =
          mvc.post()
              .uri(PATH + "/{id}/reports", 42L)
              .requestAttr(YrisHeaders.VISITOR_ID_ATTRIBUTE, VISITOR)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.hidden").isEqualTo(false);
      then(kurumiCommentService).should().report(ReportKurumiCommentCommand.byGuest(42L, VISITOR));
    }

    @Test
    @DisplayName("회원 신고자는 계정 번호다")
    void reportsAsMember() {
      given(kurumiCommentService.report(any())).willReturn(new KurumiCommentReportResult(true));

      MvcTestResult result =
          mvc.post()
              .uri(PATH + "/{id}/reports", 42L)
              .header(HEADER, String.valueOf(USER_ID))
              .requestAttr(YrisHeaders.VISITOR_ID_ATTRIBUTE, VISITOR)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.hidden").isEqualTo(true);
      then(kurumiCommentService).should().report(ReportKurumiCommentCommand.byMember(42L, USER_ID));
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
      then(kurumiCommentService).should(never()).report(any());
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

  /** 회원 본문 「존버」에 게임 결과를 싣는다 — 게임·코드는 JSON 값 그대로(따옴표·null 포함) 받는다. */
  private static String withResult(String gameJson, String codeJson) {
    return "{\"content\":\"존버\",\"result\":{\"game\":%s,\"code\":%s}}"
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
