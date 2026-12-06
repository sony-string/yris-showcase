package com.yris.core.progress.controller.external;

import static com.yris.core.progress.AuthenticatedRequestConfig.HEADER;
import static com.yris.core.progress.AuthenticatedRequestConfig.USER_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.times;

import com.yris.core.progress.AuthenticatedRequestConfig;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.AxisPoint;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.EpisodePoint;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.Item;
import com.yris.core.progress.dto.interdomain.result.ReadingHistorySyncResult;
import com.yris.core.progress.service.ReadingHistoryService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이어보기·동기화의 웹 경계 — 빈 상태와 스냅샷 형식 검증이 요점이다(케이스 17·24·25).
 *
 * <p>저장이 누적 이벤트로 바뀌어도 <b>와이어 계약은 그대로</b>다(2026-07-25 개정) — 응답의 {@code updatedAt}이 그 축 최신 이벤트의
 * {@code created_at}이 됐을 뿐, 필드 모양은 변하지 않았다. 그 파생은 서비스 아래에서 끝나므로 이 계층은 mock으로 덮는다.
 */
@WebMvcTest(ReadingHistoryController.class)
@Import(AuthenticatedRequestConfig.class)
class ReadingHistoryControllerTest {

  private static final ReadingHistoryResult EMPTY = new ReadingHistoryResult(List.of());

  private static final Instant DECLARED_AT = Instant.parse("2026-07-20T09:00:00Z");
  private static final Instant VIEWED_AT = Instant.parse("2026-07-22T01:00:00Z");

  @Autowired private MockMvcTester mvc;

  @MockitoBean private ReadingHistoryService readingHistoryService;

  @Nested
  @DisplayName("이어보기 조회")
  class Find {

    @Test
    @DisplayName("두 축이 모두 없으면 빈 목록과 200을 준다")
    void returnsEmptyList() {
      given(readingHistoryService.find(any())).willReturn(EMPTY);

      // 아직 아무것도 안 본 사용자는 오류 상황이 아니다 — 404로 만들면 소비 화면이 분기해야 한다.
      assertThat(
              mvc.get().uri("/v1/users/me/reading-history").header(HEADER, String.valueOf(USER_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.items")
          .asArray()
          .isEmpty();
    }

    @Test
    @DisplayName("두 축과 착지·제목을 계약 그대로 실어 준다")
    void mapsItemToContract() {
      given(readingHistoryService.find(any()))
          .willReturn(
              new ReadingHistoryResult(
                  List.of(
                      new Item(
                          12L,
                          "장송의 프리렌",
                          "Frieren",
                          new EpisodePoint(2, 5),
                          new AxisPoint(1, 3, DECLARED_AT),
                          new AxisPoint(2, 5, VIEWED_AT)))));

      MvcTestResult result = find();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items[0].animeId").isEqualTo(12);
      assertThat(result).bodyJson().extractingPath("$.items[0].title.ko").isEqualTo("장송의 프리렌");
      assertThat(result).bodyJson().extractingPath("$.items[0].title.en").isEqualTo("Frieren");
      assertThat(result).bodyJson().extractingPath("$.items[0].landing.season").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.items[0].landing.episode").isEqualTo(5);
      // updatedAt은 그 축 최신 이벤트의 created_at이다 — 표기는 ISO-8601 UTC(backend/api.md).
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].progress.updatedAt")
          .isEqualTo("2026-07-20T09:00:00Z");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].recentView.updatedAt")
          .isEqualTo("2026-07-22T01:00:00Z");
    }

    @Test
    @DisplayName("쓰지 않은 축은 null로 내려간다")
    void keepsUnusedAxisNull() {
      given(readingHistoryService.find(any()))
          .willReturn(
              new ReadingHistoryResult(
                  List.of(
                      new Item(
                          12L,
                          "장송의 프리렌",
                          "Frieren",
                          new EpisodePoint(1, 3),
                          new AxisPoint(1, 3, DECLARED_AT),
                          null))));

      // 선언만 한 작품도 목록에서 빠지지 않는다(D-40) — 최근 조회 자리는 null이고 착지는 진행도다.
      assertThat(find()).bodyJson().extractingPath("$.items[0].recentView").isNull();
    }

    @Test
    @DisplayName("인증 없이 오면 401 unauthenticated로 끝난다")
    void rejectsWithoutAuthentication() {
      assertThat(mvc.get().uri("/v1/users/me/reading-history"))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
  }

  @Nested
  @DisplayName("동기화 — 빈 스냅샷")
  class EmptySnapshot {

    @Test
    @DisplayName("두 축이 빈 객체여도 200이고 서버 상태를 그대로 돌려준다")
    void acceptsEmptySnapshot() {
      given(readingHistoryService.sync(any()))
          .willReturn(new ReadingHistorySyncResult(EMPTY, List.of()));

      MvcTestResult result = sync("{\"v\":1,\"progress\":{},\"recentView\":{}}");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
      assertThat(result).bodyJson().extractingPath("$.skipped").asArray().isEmpty();
    }
  }

  @Nested
  @DisplayName("동기화 — 형식 위반")
  class InvalidSnapshot {

    @Test
    @DisplayName("지원하지 않는 스키마 버전이면 400으로 전체를 거부한다")
    void rejectsUnsupportedVersion() {
      assertBadRequest(sync("{\"v\":2,\"progress\":{},\"recentView\":{}}"));
    }

    @Test
    @DisplayName("작품 id로 읽을 수 없는 키면 400으로 전체를 거부한다")
    void rejectsNonNumericKey() {
      assertBadRequest(
          sync(
              """
              {"v":1,"progress":{"abc":{"season":1,"episode":1,"updatedAt":1}},"recentView":{}}
              """));
    }

    @Test
    @DisplayName("회차가 0 이하면 400으로 전체를 거부한다")
    void rejectsNonPositiveEpisode() {
      assertBadRequest(
          sync(
              """
              {"v":1,"progress":{"1":{"season":1,"episode":0,"updatedAt":1}},"recentView":{}}
              """));
    }

    @Test
    @DisplayName("갱신 시각이 음수면 400으로 전체를 거부한다")
    void rejectsNegativeUpdatedAt() {
      assertBadRequest(
          sync(
              """
              {"v":1,"progress":{},"recentView":{"1":{"season":1,"episode":1,"updatedAt":-1}}}
              """));
    }

    @Test
    @DisplayName("형식 위반이면 병합을 시작조차 하지 않는다")
    void doesNotReachService() {
      sync("{\"v\":2,\"progress\":{},\"recentView\":{}}");

      // 부분 수용이 없다는 계약(§2)의 웹 경계 쪽 확인 — 쓰기 0건.
      then(readingHistoryService).should(times(0)).sync(any());
    }
  }

  private MvcTestResult find() {
    return mvc.get()
        .uri("/v1/users/me/reading-history")
        .header(HEADER, String.valueOf(USER_ID))
        .exchange();
  }

  private MvcTestResult sync(String body) {
    return mvc.post()
        .uri("/v1/users/me/reading-history/sync")
        .header(HEADER, String.valueOf(USER_ID))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private void assertBadRequest(MvcTestResult result) {
    assertThat(result)
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }
}
