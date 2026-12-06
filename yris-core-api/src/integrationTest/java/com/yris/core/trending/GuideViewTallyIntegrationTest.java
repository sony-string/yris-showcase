package com.yris.core.trending;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.GuideIntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;

/**
 * 가이드 조회 집계 (SPEC-FDH-401 §3 · §11 케이스 1~4).
 *
 * <p>가이드 서빙 컨텍스트를 그대로 쓴다 — 스파이를 따로 두면 컨텍스트가 하나 더 뜬다({@link GuideIntegrationTestSupport}). 그래서 집계
 * 실패(케이스 4)는 스텁이 아니라 표에 거짓 제약을 걸어 실제 쓰기를 깨서 본다(최근 조회 케이스 17과 같은 방식).
 */
class GuideViewTallyIntegrationTest extends GuideIntegrationTestSupport {

  @BeforeEach
  void publishGuide() {
    jdbcTemplate.update("delete from guide_view_tally");
    views.putMeta(frieren, 24);
    views.putSimpleBlock(frieren, "ko", 5, "episode-summary");
    // 코노스바는 상한만 있고 게시본이 없다 — 블록 0개(아직 없음)로 응답한다.
    views.putMeta(konosuba, 24);
  }

  @AfterEach
  void repairTallyWrite() {
    jdbcTemplate.execute(
        "alter table guide_view_tally drop constraint if exists tmp_force_failure");
  }

  @Test
  @DisplayName("케이스 1 — 블록이 있는 정상 조회만 센다(아직 없음·404는 세지 않는다)")
  void countsOnlyOkViews() {
    String token = session.accessToken();

    assertThat(getGuide(konosuba, "1", "1", "ko", token)).hasStatus(HttpStatus.OK);
    assertThat(getGuide(konosuba, "9", "99", "ko", token)).hasStatus(HttpStatus.NOT_FOUND);
    assertThat(getGuide(frieren, "1", "5", "ko", token)).hasStatus(HttpStatus.OK);

    assertThat(tallies()).containsExactly(frieren + "|u:" + userId);
  }

  @Test
  @DisplayName("케이스 2 — 같은 회원이 같은 작품을 같은 시간에 여러 번 열어도 한 줄이다")
  void collapsesSameHour() {
    for (int view = 0; view < 3; view++) {
      assertThat(getGuide(frieren, "1", "5", "ko", session.accessToken())).hasStatusOk();
    }

    assertThat(tallies()).hasSize(1);
  }

  @Test
  @DisplayName("케이스 3 — 비회원은 새로 만든 번호면 세지 않고, 쿠키·헤더로 돌아온 번호는 센다")
  void countsOnlyReturningVisitors() {
    assertThat(guide().exchange()).hasStatusOk();
    assertThat(tallies()).isEmpty();

    UUID cookie = UUID.randomUUID();
    UUID header = UUID.randomUUID();
    assertThat(guide().cookie(new Cookie(VisitorCookies.NAME, cookie.toString())).exchange())
        .hasStatusOk();
    assertThat(guide().header("X-Yris-Visitor-Id", header.toString()).exchange()).hasStatusOk();

    assertThat(tallies())
        .containsExactlyInAnyOrder(frieren + "|v:" + cookie, frieren + "|v:" + header);
  }

  @Test
  @DisplayName("케이스 4 — 집계 저장이 실패해도 가이드 응답은 200 그대로다")
  void tallyFailureNeverBreaksTheView() {
    jdbcTemplate.execute(
        "alter table guide_view_tally add constraint tmp_force_failure check (false)");

    assertThat(
            guide().header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken()).exchange())
        .hasStatusOk();

    assertThat(tallies()).isEmpty();
  }

  private MockMvcRequestBuilder guide() {
    return mvc.get()
        .uri("/v1/anime/{animeId}/guide", frieren)
        .param("season", "1")
        .param("episode", "5")
        .param("lang", "ko");
  }

  private List<String> tallies() {
    return jdbcTemplate.queryForList(
        "select anime_id || '|' || viewer_key from guide_view_tally", String.class);
  }
}
