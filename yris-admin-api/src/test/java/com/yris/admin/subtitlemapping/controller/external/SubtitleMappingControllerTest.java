package com.yris.admin.subtitlemapping.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.admin.subtitlemapping.dto.interdomain.command.MapSubtitleFileCommand;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.Absence;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.Row;
import com.yris.admin.subtitlemapping.dto.interdomain.result.SubtitleMappingStatusResult.RowStatus;
import com.yris.admin.subtitlemapping.exception.SubtitleMappingException;
import com.yris.admin.subtitlemapping.service.SubtitleMappingService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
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

/**
 * 자막 매핑 탭의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>와 <strong>수행자가 어디서 오는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 판정이 아니라 그 판정이 나른 값이 SPEC §3이 정한 이름·형태로 직렬화되는가이고, 판정 자체는 단위·통합 테스트가
 * 본다.
 *
 * <p>거부 응답의 {@code detail}이 계약 사유 <strong>원문 그대로</strong>인지도 이 경계의 몫이다 — 슬러그 하나가 거부 갈래 전부를 덮으므로 화면이
 * 행에 붙일 문면은 {@code detail}이 나른다(FR-5).
 */
@WebMvcTest(SubtitleMappingController.class)
@Import(AdminSessionTestSupport.class)
class SubtitleMappingControllerTest {

  private static final String FILE_URL = "https://subs.example/entry/1001/files/one-piece-02.ja.srt";

  @Autowired private MockMvcTester mvc;

  @MockitoBean private SubtitleMappingService subtitleMappingService;

  @Nested
  @DisplayName("회차 축 조회")
  class MappingList {

    @Test
    @DisplayName("판정된 행·요약이 SPEC §3 필드 이름으로 실린다")
    void serializesRowsAndSummary() {
      given(subtitleMappingService.mappingStatus(21L))
          .willReturn(
              new SubtitleMappingStatusResult(
                  "subs",
                  3,
                  2,
                  List.of(
                      new Row(
                          1,
                          RowStatus.auto,
                          "one-piece-01.ja.srt",
                          null,
                          "ONE PIECE",
                          "https://subs.example/entry/1001",
                          2,
                          null),
                      new Row(2, RowStatus.none, null, null, null, null, 0, null),
                      new Row(
                          5,
                          RowStatus.absence_suspected,
                          null,
                          null,
                          null,
                          null,
                          0,
                          new Absence(2, "배정 자막 0건", "", "")))));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/21/subtitle-mappings")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"source": "subs", "axisSize": 3, "unmappedCount": 2,
               "rows": [
                 {"episodeOrdinal": 1, "status": "auto", "file": "one-piece-01.ja.srt",
                  "fileUrl": null, "entry": "ONE PIECE",
                  "entryUrl": "https://subs.example/entry/1001", "fileCount": 2, "absence": null},
                 {"episodeOrdinal": 2, "status": "none", "file": null, "fileUrl": null,
                  "entry": null, "entryUrl": null, "fileCount": 0, "absence": null},
                 {"episodeOrdinal": 5, "status": "absence_suspected",
                  "absence": {"candidateCount": 2, "marker": "배정 자막 0건",
                              "sourceEntry": "", "sourceEntryUrl": ""}}]}
              """);
    }

    /** 케이스 9 — 등록 표면 행 부재 = 없는 작품. 등록됐으나 미처리는 404가 아니라 빈 축 200이다(그 판정은 service 단위 테스트). */
    @Test
    @DisplayName("미등록 작품은 404 not-found다")
    void rejectsUnknownAnime() {
      given(subtitleMappingService.mappingStatus(999L))
          .willThrow(SubtitleMappingException.notFound("등록 표면에 그 작품이 없다: 999"));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/999/subtitle-mappings")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "not-found"}""");
    }
  }

  @Nested
  @DisplayName("주소 직접 매핑")
  class MapSubtitleFile {

    /** 케이스 12 슬라이스 갈래 — 주소는 본문이, 수행자는 세션이 나른다. 본문 행위자는 무시된다. */
    @Test
    @DisplayName("주소는 본문에서, 수행자는 세션에서 온다 — 200 빈 바디")
    void takesUrlFromBodyAndActorFromSession() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/subtitle-mappings/2")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"fileUrl": "%s", "actorName": "남의 이름"}"""
                          .formatted(FILE_URL))
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<MapSubtitleFileCommand> captor =
          ArgumentCaptor.forClass(MapSubtitleFileCommand.class);
      then(subtitleMappingService).should().mapSubtitleFile(captor.capture());
      assertThat(captor.getValue().animeId()).isEqualTo(21L);
      assertThat(captor.getValue().episodeOrdinal()).isEqualTo(2);
      assertThat(captor.getValue().fileUrl()).isEqualTo(FILE_URL);
      assertThat(captor.getValue().actorName()).as("수행자 이름은 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }

    /** 거부 사유 원문이 detail로 나가야 화면이 행에 그대로 표시한다(FR-5 — 조용한 성공 금지). */
    @Test
    @DisplayName("계약 거부는 409 contract-rejected + 사유 원문 detail이다")
    void exposesContractRejection() {
      willThrow(SubtitleMappingException.contractRejected("자막 파일 주소는 https 절대 주소다: http://x"))
          .given(subtitleMappingService)
          .mapSubtitleFile(any());

      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/subtitle-mappings/2")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"fileUrl": "http://x"}""")
                  .exchange())
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "contract-rejected", "detail": "자막 파일 주소는 https 절대 주소다: http://x"}""");
    }

    /** 케이스 16 슬라이스 갈래 — 장애는 거부와 갈린다. 한 슬러그로 뭉치면 어드민이 원인을 모른 채 무한 재시도한다. */
    @Test
    @DisplayName("계약 장애는 503 upstream-unavailable이다")
    void exposesUpstreamFailure() {
      willThrow(SubtitleMappingException.upstreamUnavailable("connection refused"))
          .given(subtitleMappingService)
          .mapSubtitleFile(any());

      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/subtitle-mappings/2")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"fileUrl": "%s"}"""
                          .formatted(FILE_URL))
                  .exchange())
          .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "upstream-unavailable"}""");
    }

    /** 케이스 17 — 경로 변수 형식 오류는 프레임워크 몫이고 슬러그는 invalid-request로 덮인다(ARCH §5). */
    @Test
    @DisplayName("비정수 통산 회차는 400 invalid-request다")
    void rejectsNonIntegerOrdinal() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/subtitle-mappings/abc")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"fileUrl": "%s"}"""
                          .formatted(FILE_URL))
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "invalid-request"}""");

      then(subtitleMappingService).should(never()).mapSubtitleFile(any());
    }

    /** 인증 없는 호출은 인터셉터가 막는다 — 계약까지 가지 않는다. */
    @Test
    @DisplayName("세션이 없으면 401이고 service를 부르지 않는다")
    void rejectsUnauthenticatedWrite() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/subtitle-mappings/2")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"fileUrl": "%s"}"""
                          .formatted(FILE_URL))
                  .exchange())
          .hasStatus(HttpStatus.UNAUTHORIZED);

      then(subtitleMappingService).should(never()).mapSubtitleFile(any());
      then(subtitleMappingService).should(never()).mappingStatus(anyLong());
    }
  }
}
