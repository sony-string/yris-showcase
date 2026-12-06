package com.yris.cowatch.tierlist;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 공유 미리보기 — 실제 HTTP·RDS로 오류 매핑과 302를 본다(SPEC-FDH-392-og-page 케이스 4·6·10·11·12). 웹 주소는 아무도 듣지 않는 포트라
 * 앱 HTML 틀을 읽지 못하고, 포스터 주소({@code https://asset.test})도 받지 못한다. 200 HTML·그림은 서비스·컨트롤러 테스트가 본다.
 */
class TierWebPageIntegrationTest extends TierIntegrationTestSupport {

  static final String WEB = "http://127.0.0.1:9";

  String location(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(302);
    assertThat(response.headers().firstValue("Cache-Control")).contains("max-age=60, public");
    return response.headers().firstValue("Location").orElseThrow();
  }

  void placeInS(String boardId, long itemId, String sortKey) {
    jdbc.update(
        "INSERT INTO tier_placement (board_id, item_id, tier, sort_key, seq) VALUES (?, ?, 'S', ?, 1)",
        boardRowId(boardId),
        itemId,
        sortKey);
  }

  @Test
  @DisplayName("없는 티어표·형식이 틀린 boardId의 첫 HTML은 404 tier-board-not-found다")
  void pageNotFound() throws Exception {
    problem(
        call("GET", "/v1/web-pages/event/tierlists/t_" + "0".repeat(32), null, null, null),
        404,
        "tier-board-not-found");
    problem(
        call("GET", "/v1/web-pages/event/tierlists/not-a-board", null, null, null),
        404,
        "tier-board-not-found");
  }

  @Test
  @DisplayName("앱 HTML 틀을 한 번도 읽지 못했으면 있는 티어표의 첫 HTML은 503 web-page-unavailable이다")
  void pageUnavailableWithoutTemplate() throws Exception {
    String boardId = createBoard(UUID.randomUUID(), "가을 신작");

    problem(
        call(
            "GET", "/v1/web-pages/event/tierlists/" + boardId + "?share_lang=en", null, null, null),
        503,
        "web-page-unavailable");
  }

  @Test
  @DisplayName("그림은 없는 티어표·형식이 틀린 boardId·빈 S 줄이면 404가 아니라 기본 그림으로 302다")
  void imageDefaults() throws Exception {
    String boardId = createBoard(UUID.randomUUID(), "빈 티어표");
    placeInS(boardId, item("포스터 없음", "ACTIVE"), "a0");
    jdbc.update("UPDATE tier_item SET poster_asset_key = NULL");

    assertThat(
            location(
                call(
                    "GET",
                    "/v1/web-pages/event/tierlists/t_" + "0".repeat(32) + "/og/000000000000.png",
                    null,
                    null,
                    null)))
        .isEqualTo(WEB + "/og-image.jpg");
    assertThat(
            location(
                call(
                    "GET",
                    "/v1/web-pages/event/tierlists/not-a-board/og/000000000000.png",
                    null,
                    null,
                    null)))
        .isEqualTo(WEB + "/og-image.jpg");
    assertThat(
            location(
                call(
                    "GET",
                    "/v1/web-pages/event/tierlists/" + boardId + "/og/000000000000.png",
                    null,
                    null,
                    null)))
        .isEqualTo(WEB + "/og-image.jpg");
  }

  @Test
  @DisplayName("S 줄의 옛 판은 지금 판 주소로 302이고, 지금 판이어도 포스터를 하나도 받지 못하면 기본 그림으로 302다")
  void imageRedirects() throws Exception {
    String boardId = createBoard(UUID.randomUUID(), "가을 신작");
    placeInS(boardId, item("프리렌", "ACTIVE"), "a0");
    placeInS(boardId, item("보관작", "ARCHIVED"), "a1");

    String current =
        location(
            call(
                "GET",
                "/v1/web-pages/event/tierlists/" + boardId + "/og/000000000000.png",
                null,
                null,
                null));

    assertThat(current).matches(WEB + "/event/tierlists/" + boardId + "/og/[0-9a-f]{12}\\.png");
    String currentPath = "/v1/web-pages" + URI.create(current).getPath();
    assertThat(location(call("GET", currentPath, null, null, null)))
        .isEqualTo(WEB + "/og-image.jpg");
  }
}
