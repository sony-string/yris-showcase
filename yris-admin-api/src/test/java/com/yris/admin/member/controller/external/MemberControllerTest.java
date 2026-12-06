package com.yris.admin.member.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.member.dto.interdomain.command.ChangeMemberNicknameCommand;
import com.yris.admin.member.dto.interdomain.query.MemberDetailQuery;
import com.yris.admin.member.dto.interdomain.query.MemberSearchQuery;
import com.yris.admin.member.dto.interdomain.result.MemberNicknameChangeResult;
import com.yris.admin.member.dto.interdomain.result.MemberPageResult;
import com.yris.admin.member.service.MemberService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * 회원 관리 엔드포인트의 HTTP 경계 — 본문 읽기 실패·JSON 아닌 본문·DB 연결 실패가 어떤 슬러그로 나가는가(케이스 24·35·69·70).
 *
 * <p>조회·잠금·기록 순서는 통합 테스트가 실제 표 위에서 본다. 여기서 고정하는 것은 «service 에 닿기 전에 끊기는 요청»이 계약 슬러그를 다는가와, 행위자가 본문이
 * 아니라 세션에서 오는가다.
 */
@WebMvcTest(MemberController.class)
@Import(AdminSessionTestSupport.class)
class MemberControllerTest {

  private static final String UID = "01999a4e-7c3b-7d21-9f40-2b6c1e8a5d07";

  private static final String CHANGE_BODY =
      """
      {"nickname":"아리스","reason":"전화번호 포함",
       "expectedNickname":"길동01012345678","expectedNicknameCode":"507311"}
      """;

  @Autowired private MockMvcTester mvc;

  @MockitoBean private MemberService memberService;

  @Nested
  @DisplayName("본문 읽기")
  class BodyReading {

    @Test
    @DisplayName("케이스 69 — page \"abc\" · 깨진 JSON · 본문 없음은 각각 400 invalid-request, service 0회")
    void rejectsUnreadableSearchBody() {
      for (String body : new String[] {"{\"page\":\"abc\"}", "{\"by\":", ""}) {
        assertThat(post("/v1/members/search", MediaType.APPLICATION_JSON, body))
            .as("본문 %s", body)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      verifyNoInteractions(memberService);
    }

    @Test
    @DisplayName("케이스 35 — 변경 본문이 깨진 JSON 이면 400 invalid-request")
    void rejectsBrokenChangeBody() {
      assertThat(
              post(
                  "/v1/members/" + UID + "/nickname-changes",
                  MediaType.APPLICATION_JSON,
                  "{\"nickname\":"))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      verifyNoInteractions(memberService);
    }

    @Test
    @DisplayName("케이스 70 — 두 POST 에 text/plain 이면 415 invalid-request, service 0회")
    void rejectsNonJsonBody() {
      MvcTestResult search =
          post("/v1/members/search", MediaType.TEXT_PLAIN, "{\"by\":\"nickname\",\"q\":\"아리\"}");
      MvcTestResult change =
          post("/v1/members/" + UID + "/nickname-changes", MediaType.TEXT_PLAIN, CHANGE_BODY);

      for (MvcTestResult result : List.of(search, change)) {
        assertThat(result)
            .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      verifyNoInteractions(memberService);
    }

    @Test
    @DisplayName("모르는 키는 무시하고, 검색 본문 칸은 받은 그대로 service 로 간다")
    void passesSearchFieldsUntouched() {
      given(memberService.search(any())).willReturn(new MemberPageResult(List.of(), 2, 50, 0));

      assertThat(
              post(
                  "/v1/members/search",
                  MediaType.APPLICATION_JSON,
                  "{\"by\":\" email \",\"q\":\" a@b.c \",\"page\":2,\"size\":50,\"extra\":1}"))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.page")
          .isEqualTo(2);

      ArgumentCaptor<MemberSearchQuery> captor = ArgumentCaptor.forClass(MemberSearchQuery.class);
      then(memberService).should().search(captor.capture());
      assertThat(captor.getValue().by()).isEqualTo(" email ");
      assertThat(captor.getValue().q()).isEqualTo(" a@b.c ");
      assertThat(captor.getValue().page()).isEqualTo(2);
      assertThat(captor.getValue().size()).isEqualTo(50);
    }

    @Test
    @DisplayName("행위자는 세션에서 온다 — 본문의 actorName 은 무시된다")
    void takesActorFromSession() {
      given(memberService.changeNickname(any()))
          .willReturn(new MemberNicknameChangeResult("아리스", "052781"));

      assertThat(
              post(
                  "/v1/members/" + UID + "/nickname-changes",
                  MediaType.APPLICATION_JSON,
                  CHANGE_BODY.replace("{", "{\"actorName\":\"admin-evil\",")))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo("{\"nickname\":\"아리스\",\"nicknameCode\":\"052781\"}");

      ArgumentCaptor<ChangeMemberNicknameCommand> captor =
          ArgumentCaptor.forClass(ChangeMemberNicknameCommand.class);
      then(memberService).should().changeNickname(captor.capture());
      assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
      assertThat(captor.getValue().uid()).isEqualTo(UID);
    }
  }

  @Nested
  @DisplayName("DB 연결 실패")
  class DatabaseUnavailable {

    @Test
    @DisplayName("케이스 24 — 목록·상세·변경 모두 503 upstream-unavailable")
    void mapsConnectionFailureTo503() {
      CannotCreateTransactionException failure =
          new CannotCreateTransactionException("connection refused");
      willThrow(failure).given(memberService).search(any(MemberSearchQuery.class));
      willThrow(failure).given(memberService).detail(any(MemberDetailQuery.class));
      willThrow(failure)
          .given(memberService)
          .changeNickname(any(ChangeMemberNicknameCommand.class));

      List<MvcTestResult> results =
          List.of(
              post("/v1/members/search", MediaType.APPLICATION_JSON, "{}"),
              mvc.get().uri("/v1/members/" + UID).session(authenticatedSession()).exchange(),
              post(
                  "/v1/members/" + UID + "/nickname-changes",
                  MediaType.APPLICATION_JSON,
                  CHANGE_BODY));

      for (MvcTestResult result : results) {
        assertThat(result)
            .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("upstream-unavailable");
        assertThat(result)
            .bodyJson()
            .extractingPath("$.detail")
            .isEqualTo("database unavailable: CannotCreateTransactionException");
      }
    }
  }

  private MvcTestResult post(String uri, MediaType contentType, String body) {
    return mvc.post()
        .uri(uri)
        .session(authenticatedSession(ACCOUNT_ID, Instant.parse("2026-08-16T00:00:00Z")))
        .contentType(contentType)
        .content(body)
        .exchange();
  }
}
