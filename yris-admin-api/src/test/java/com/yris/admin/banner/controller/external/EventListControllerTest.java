package com.yris.admin.banner.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.admin.banner.dto.interdomain.command.ReplaceEventListCommand;
import com.yris.admin.banner.dto.interdomain.result.EventListItemResult;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.banner.service.EventListService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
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

/**
 * 이벤트 목록 엔드포인트의 HTTP 경계(core-web #179) — 응답 모양, 본문을 받은 순서 그대로 넘기는가, 행위자가 세션에서 오는가, service 에 닿기 전에
 * 끊기는 요청이 어떤 슬러그로 나가는가. DB 에 무엇이 쓰이는지는 통합 테스트({@code EventListIT})가 본다.
 */
@WebMvcTest(EventListController.class)
@Import(AdminSessionTestSupport.class)
class EventListControllerTest {

  private static final String PATH = "/v1/event-list";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private EventListService eventListService;

  @Test
  @DisplayName("조회 — [{bannerId, position, isNew}]만 싣는다")
  void rendersList() {
    given(eventListService.list())
        .willReturn(
            List.of(new EventListItemResult(2, 1, true), new EventListItemResult(7, 3, false)));

    assertThat(mvc.get().uri(PATH).session(authenticatedSession()).exchange())
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(
            """
            [{"bannerId":2,"position":1,"isNew":true},{"bannerId":7,"position":3,"isNew":false}]
            """);
  }

  @Test
  @DisplayName("저장 — 항목을 배열 순서 그대로 넘기고 행위자는 세션에서 온다(본문의 actorName 무시), 응답은 조회와 같은 모양")
  void passesItemsInOrderAndTakesActorFromSession() {
    given(eventListService.replace(any()))
        .willReturn(
            List.of(new EventListItemResult(9, 1, false), new EventListItemResult(2, 2, true)));

    assertThat(
            put(
                """
                {"items":[{"bannerId":9,"isNew":false},{"bannerId":2,"isNew":true}],
                 "actorName":"admin-evil"}
                """))
        .hasStatusOk()
        .bodyJson()
        .isStrictlyEqualTo(
            """
            [{"bannerId":9,"position":1,"isNew":false},{"bannerId":2,"position":2,"isNew":true}]
            """);

    ArgumentCaptor<ReplaceEventListCommand> captor =
        ArgumentCaptor.forClass(ReplaceEventListCommand.class);
    then(eventListService).should().replace(captor.capture());
    assertThat(captor.getValue().items())
        .containsExactly(
            new ReplaceEventListCommand.Item(9L, false),
            new ReplaceEventListCommand.Item(2L, true));
    assertThat(captor.getValue().actorName()).isEqualTo(ACCOUNT_ID);
  }

  @Test
  @DisplayName("저장 — items가 빠지거나 isNew가 빠지면 원문(null) 그대로 넘긴다, 판정은 service 몫이다")
  void passesMissingValuesAsNull() {
    given(eventListService.replace(any())).willReturn(List.of());

    assertThat(put("{}")).hasStatusOk();
    assertThat(put("{\"items\":[{\"bannerId\":3}]}")).hasStatusOk();

    ArgumentCaptor<ReplaceEventListCommand> captor =
        ArgumentCaptor.forClass(ReplaceEventListCommand.class);
    then(eventListService).should(times(2)).replace(captor.capture());
    assertThat(captor.getAllValues().get(0).items()).isNull();
    assertThat(captor.getAllValues().get(1).items())
        .containsExactly(new ReplaceEventListCommand.Item(3L, null));
  }

  @Test
  @DisplayName("저장 — service의 형식 위반은 400 invalid-request이고 field가 어긴 칸이다")
  void mapsInvalidRequest() {
    willThrow(MainBannerException.invalidRequest("items[1].bannerId", "is a duplicate: 2"))
        .given(eventListService)
        .replace(any());

    MvcTestResult result =
        put("{\"items\":[{\"bannerId\":2,\"isNew\":true},{\"bannerId\":2,\"isNew\":false}]}");

    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    assertThat(result).bodyJson().extractingPath("$.field").isEqualTo("items[1].bannerId");
    assertThat(result)
        .bodyJson()
        .extractingPath("$.detail")
        .isEqualTo("items[1].bannerId is a duplicate: 2");
  }

  @Test
  @DisplayName("저장 — 깨진 JSON이면 400 invalid-request, service 0회")
  void rejectsUnreadableBody() {
    assertThat(put("{\"items\":["))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    verifyNoInteractions(eventListService);
  }

  @Test
  @DisplayName("세션이 없으면 조회·저장 모두 401 unauthenticated, service 0회")
  void requiresSession() {
    MvcTestResult get = mvc.get().uri(PATH).exchange();
    MvcTestResult put =
        mvc.put()
            .uri(PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"items\":[]}")
            .exchange();

    for (MvcTestResult result : List.of(get, put)) {
      assertThat(result)
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
    verifyNoInteractions(eventListService);
  }

  private MvcTestResult put(String body) {
    return mvc.put()
        .uri(PATH)
        .session(authenticatedSession())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }
}
