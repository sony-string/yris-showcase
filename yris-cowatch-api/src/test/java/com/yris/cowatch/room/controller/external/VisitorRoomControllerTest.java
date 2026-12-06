package com.yris.cowatch.room.controller.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.dto.interdomain.query.LobbyPageQuery;
import com.yris.cowatch.room.dto.interdomain.result.LobbyAnimeResult;
import com.yris.cowatch.room.dto.interdomain.result.LobbyPageResult;
import com.yris.cowatch.room.dto.interdomain.result.LobbyRoomResult;
import com.yris.cowatch.room.service.LobbyService;
import com.yris.cowatch.room.service.RoomConfig;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 비회원 로비 목록 REST 경계 — 쿼리를 조회 조건으로 옮기는 것, 형식 위반 400, 캐시 헤더, 응답 모양. */
@WebMvcTest(controllers = VisitorRoomController.class)
@Import(RoomConfig.class)
class VisitorRoomControllerTest {

  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");

  @Autowired private MockMvcTester mvc;
  @MockitoBean private LobbyService lobby;

  private static LobbyPageResult page() {
    return new LobbyPageResult(
        List.of(
            new LobbyRoomResult(
                "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c",
                "3기 정주행",
                RoomStatus.LIVE,
                RoomVisibility.PUBLIC,
                new RoomAnime(17, 9L, new AnimeTitle("진격의 거인", "Attack on Titan"), null, null),
                new EpisodeRange(new EpisodeRef(4127, 2, 1), new EpisodeRef(4138, 2, 12)),
                new EpisodeRef(4131, 2, 5),
                new RoomHost(HOST, null, null),
                3,
                Instant.parse("2026-09-30T00:00:00Z"),
                null,
                Instant.parse("2026-09-30T12:00:00Z"),
                OttProvider.NETFLIX)),
        List.of(
            new LobbyAnimeResult(17, 9L, new AnimeTitle("진격의 거인", null), 1),
            new LobbyAnimeResult(23, null, new AnimeTitle("예시 작품", null), 1)),
        "next",
        1);
  }

  @Test
  @DisplayName("쿼리를 그대로 조회 조건으로 넘기고 200에 max-age=30, public을 싣는다")
  void passesQueryAndCaches() {
    when(lobby.page(any())).thenReturn(page());

    MvcTestResult result =
        mvc.get()
            .uri("/v1/visitors/rooms")
            .param("sort", "created_at_desc")
            .param("visibility", "PRIVATE")
            .param("cowatchTitleId", "17")
            .param("title", "정주행")
            .param("cursor", "abc")
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
        .isEqualTo("max-age=30, public");
    verify(lobby)
        .page(new LobbyPageQuery("created_at_desc", RoomVisibility.PRIVATE, 17L, "정주행", "abc"));
  }

  @Test
  @DisplayName("쿼리 없이 같은 이름의 요청 헤더만 오면 파라미터 없는 요청과 같은 조건으로 넘긴다")
  void ignoresSameNamedHeaders() {
    when(lobby.page(any())).thenReturn(page());

    MvcTestResult result =
        mvc.get()
            .uri("/v1/visitors/rooms")
            .header("Sort", "created_at_desc")
            .header("Visibility", "PRIVATE")
            .header("CowatchTitleId", "17")
            .header("Title", "XYZ")
            .header("Cursor", "abc")
            .exchange();

    assertThat(result).hasStatusOk();
    verify(lobby).page(new LobbyPageQuery(null, null, null, null, null));
  }

  @Test
  @DisplayName("없는 값은 생략하지 않고 null로 싣는다")
  void keepsNullFields() {
    when(lobby.page(any())).thenReturn(page());

    MvcTestResult result = mvc.get().uri("/v1/visitors/rooms").exchange();

    assertThat(result)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"items": [{"roomId": "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c", "status": "LIVE",
              "visibility": "PUBLIC", "endedAt": null,
              "anime": {"cowatchTitleId": 17, "animeId": 9, "coverAssetUrl": null,
                        "bannerAssetUrl": null},
              "host": {"nickname": null, "nicknameCode": null},
              "nowEpisode": {"cowatchEpisodeId": 4131, "season": 2, "episode": 5}}],
             "facets": {"animes": [
               {"cowatchTitleId": 17, "animeId": 9, "title": {"ko": "진격의 거인", "en": null},
                "roomCount": 1},
               {"cowatchTitleId": 23, "animeId": null, "title": {"ko": "예시 작품", "en": null},
                "roomCount": 1}]},
             "nextCursor": "next", "total": 1}
            """);
  }

  @Test
  @DisplayName("편성 방의 scheduledStartsAt을 ISO-8601 UTC로 싣는다(편성표 계약 「봇 방과 잇기」)")
  void carriesScheduledStartsAt() {
    when(lobby.page(any())).thenReturn(page());

    MvcTestResult result = mvc.get().uri("/v1/visitors/rooms").exchange();

    assertThat(result)
        .bodyJson()
        .extractingPath("$.items[0].scheduledStartsAt")
        .isEqualTo("2026-09-30T12:00:00Z");
  }

  @ParameterizedTest(name = "{0}={1}")
  @CsvSource({"sort, popular", "visibility, public", "cowatchTitleId, abc", "cowatchTitleId, 0"})
  @DisplayName("허용값이 아닌 값은 서비스를 부르지 않고 400 invalid-request에 no-store다")
  void rejectsFormatErrors(String name, String value) {
    MvcTestResult result = mvc.get().uri("/v1/visitors/rooms").param(name, value).exchange();

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("invalid-request");
    assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    // 거부된 값은 본문 어디에도 되돌려 보내지 않는다 — 검색·필터 값은 남기지 않는다.
    assertThat(result)
        .bodyJson()
        .extractingPath("$.detail")
        .asString()
        .isEqualTo("Invalid request content.");
    verifyNoInteractions(lobby);
  }

  @Test
  @DisplayName("값이 빈 방 종류·작품은 없는 값으로 넘긴다")
  void treatsEmptyTypedParamsAsAbsent() {
    when(lobby.page(any())).thenReturn(page());

    mvc.get()
        .uri("/v1/visitors/rooms")
        .param("visibility", "")
        .param("cowatchTitleId", "")
        .param("sort", "")
        .exchange();

    verify(lobby).page(new LobbyPageQuery("", null, null, null, null));
  }
}
