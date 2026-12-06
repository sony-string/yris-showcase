package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.GuideIntegrationTestSupport;
import com.yris.core.testsupport.CapturedUsageEvents;
import com.yris.core.testsupport.CapturedUsageEvents.Event;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/** 둘러보기 이용 사건 — 홈·작품 목록·랜딩·회차 목록·가이드 조회·진행도 선언과 방문자 번호 출처·기록 거부. */
class BrowseUsageEventIntegrationTest extends GuideIntegrationTestSupport {

  private static final String ENTRY_HEADER = "X-Yris-Entry";
  private static final String OPEN_FROM_HEADER = "X-Yris-Open-From";
  private static final String NO_TRACK_HEADER = "X-Yris-No-Track";
  private static final String GPC_HEADER = "Sec-GPC";

  private CapturedUsageEvents events;

  @BeforeEach
  void startCapture() {
    events = CapturedUsageEvents.start();
  }

  @AfterEach
  void stopCapture() {
    events.close();
  }

  private Event single(String message) {
    List<Event> found = events.of(message);
    assertThat(found).as(message).hasSize(1);
    return found.getFirst();
  }

  private MockMvcRequestBuilder guide(int season, int episode) {
    return mvc.get()
        .uri("/v1/anime/{animeId}/guide", frieren)
        .param("season", String.valueOf(season))
        .param("episode", String.valueOf(episode))
        .param("lang", "ko");
  }

  private void publishThirdEpisode() {
    views.putMeta(frieren, 3);
    views.putSimpleBlock(frieren, "ko", 3, "episode-summary");
  }

  private static String visitorSetCookie(MvcTestResult result) {
    return result.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
        .filter(value -> value.startsWith(VisitorCookies.NAME + "="))
        .findFirst()
        .orElse(null);
  }

  @Nested
  @DisplayName("방문자 번호와 기록 거부")
  class Visitor {

    @Test
    @DisplayName("케이스 17 — 유효한 쿠키 + Sec-GPC: 1이면 번호 없이 opted_out 한 건이고 응답·쿠키 동작은 같다")
    void dropsVisitorIdOnGpc() {
      publishThirdEpisode();
      UUID cookie = UUID.randomUUID();
      MvcTestResult plain =
          guide(1, 3).cookie(new Cookie(VisitorCookies.NAME, cookie.toString())).exchange();
      events.clear();

      MvcTestResult optedOut =
          guide(1, 3)
              .cookie(new Cookie(VisitorCookies.NAME, cookie.toString()))
              .header(GPC_HEADER, "1")
              .exchange();

      assertThat(single("guide.view").fields())
          .containsEntry("visitor_id", null)
          .containsEntry("visitor_source", "opted_out");
      assertThat(optedOut).hasStatusOk();
      assertThat(bodyOf(optedOut)).isEqualTo(bodyOf(plain));
      assertThat(visitorSetCookie(optedOut)).isEqualTo(visitorSetCookie(plain)).isNull();
      assertThat(optedOut.getResponse().getHeader("X-Yris-Visitor-Id"))
          .isEqualTo(cookie.toString());
    }

    @Test
    @DisplayName("케이스 58 — 쿠키·헤더 없는 요청의 거부 표시는 번호 없이 new이고 쿠키는 그대로 발급한다")
    void keepsNewSourceOnOptOut() {
      publishThirdEpisode();

      for (String header : new String[] {GPC_HEADER, NO_TRACK_HEADER}) {
        events.clear();
        MvcTestResult result = guide(1, 3).header(header, "1").exchange();

        assertThat(single("guide.view").fields())
            .containsEntry("visitor_id", null)
            .containsEntry("visitor_source", "new");
        assertThat(visitorSetCookie(result)).isNotNull();
      }
    }

    @Test
    @DisplayName("케이스 19 — 값이 1이 아닌 거부 헤더면 쿠키 번호가 그대로 실린다")
    void keepsVisitorIdForOtherValues() {
      publishThirdEpisode();
      UUID cookie = UUID.randomUUID();

      guide(1, 3)
          .cookie(new Cookie(VisitorCookies.NAME, cookie.toString()))
          .header(GPC_HEADER, "0")
          .header(NO_TRACK_HEADER, "yes")
          .exchange();

      assertThat(single("guide.view").fields())
          .containsEntry("visitor_id", cookie.toString())
          .containsEntry("visitor_source", "cookie");
    }
  }

  @Nested
  @DisplayName("홈·작품 목록·랜딩")
  class Listing {

    private MockMvcRequestBuilder list(String lang) {
      return mvc.get().uri("/v1/anime").param("lang", lang);
    }

    @Test
    @DisplayName("케이스 35 — 홈 200은 home/view 한 건이고 쿠키 출처를 싣는다")
    void recordsHome() {
      UUID cookie = UUID.randomUUID();

      MvcTestResult result =
          mvc.get()
              .uri("/v1/main")
              .param("lang", "ko")
              .cookie(new Cookie(VisitorCookies.NAME, cookie.toString()))
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(single("home.view").fields())
          .containsEntry("visitor_id", cookie.toString())
          .containsEntry("visitor_source", "cookie");
    }

    @Test
    @DisplayName("케이스 36 — 검색어가 없거나 공백이면 anime_list/view, result_count는 응답 개수(숫자)다")
    void recordsListView() {
      assertThat(list("ko").exchange()).hasStatusOk();
      assertThat(list("ko").param("q", "   ").exchange()).hasStatusOk();

      assertThat(events.of("anime_list.view"))
          .hasSize(2)
          .allSatisfy(
              event ->
                  assertThat(event.fields())
                      .containsEntry("result_count", 2)
                      .containsEntry("lang", "ko"));
    }

    @Test
    @DisplayName("케이스 37 — 결과 0개 검색은 anime_list/search, result_count=0이고 검색어가 어디에도 없다")
    void recordsSearchWithoutQueryText() {
      assertThat(list("ko").param("q", "진격").exchange()).hasStatusOk();

      Event event = single("anime_list.search");
      assertThat(event.fields()).containsEntry("result_count", 0).containsEntry("lang", "ko");
      assertThat(event.fields().toString()).doesNotContain("진격");
      assertThat(events.of("anime_list.view")).isEmpty();
    }

    @Test
    @DisplayName("케이스 38 — 인증 헤더가 있는데 식별에 실패한 401은 사건이 없다")
    void recordsNothingOnUnauthenticated() {
      assertThat(list("ko").header(HttpHeaders.AUTHORIZATION, "Bearer invalid").exchange())
          .hasStatus(401);

      assertThat(events.all()).isEmpty();
    }

    @Test
    @DisplayName("케이스 59 — 랜딩 포스터 목록은 landing/view 한 건(lang만)이고 응답은 헤더 없을 때와 같다")
    void recordsLanding() {
      MvcTestResult plain = list("en").exchange();
      events.clear();

      MvcTestResult landing = list("en").header(ENTRY_HEADER, "landing").exchange();

      Event event = single("landing.view");
      assertThat(event.fields()).containsEntry("lang", "en").doesNotContainKey("result_count");
      assertThat(events.of("anime_list.view")).isEmpty();
      assertThat(events.of("anime_list.search")).isEmpty();
      assertThat(bodyOf(landing)).isEqualTo(bodyOf(plain));
    }

    @Test
    @DisplayName("케이스 60 — 문의 양식의 작품 검색·티어표 홍보 띠는 검색어 유무와 관계없이 사건이 없고 응답은 같다")
    void recordsNothingForInquiryLookup() {
      MvcTestResult plainSearch = list("ko").param("q", "진격").exchange();
      MvcTestResult plainList = list("ko").exchange();
      events.clear();

      MvcTestResult search =
          list("ko").param("q", "진격").header(ENTRY_HEADER, "inquiry_lookup").exchange();
      MvcTestResult listed = list("ko").header(ENTRY_HEADER, "inquiry_lookup").exchange();
      MvcTestResult promo = list("ko").header(ENTRY_HEADER, "tier_promo").exchange();

      assertThat(events.all()).isEmpty();
      assertThat(bodyOf(search)).isEqualTo(bodyOf(plainSearch));
      assertThat(bodyOf(listed)).isEqualTo(bodyOf(plainList));
      assertThat(bodyOf(promo)).isEqualTo(bodyOf(plainList));
    }

    @Test
    @DisplayName("케이스 61 — 정확히 일치하지 않는 진입 경로는 작품 목록 사건이고, 검색어 + landing은 landing/view다")
    void treatsOtherEntriesAsList() {
      for (String entry : new String[] {"LANDING", " landing", "picker_list", "foo"}) {
        list("ko").header(ENTRY_HEADER, entry).exchange();
      }
      list("ko").param("q", "진격").header(ENTRY_HEADER, "landing").exchange();

      assertThat(events.of("anime_list.view")).hasSize(4);
      assertThat(single("landing.view").fields()).doesNotContainKey("result_count");
      assertThat(events.of("anime_list.search")).isEmpty();
    }
  }

  @Nested
  @DisplayName("회차 목록")
  class EpisodePicker {

    private MockMvcRequestBuilder episodes() {
      return mvc.get().uri("/v1/anime/{animeId}/episodes", frieren).param("lang", "ko");
    }

    @Test
    @DisplayName("케이스 39 — 회차 목록 200은 episode_picker/open, anime_id는 숫자, 헤더가 없으면 open_from=null이다")
    void recordsOpen() {
      assertThat(episodes().exchange()).hasStatusOk();

      assertThat(single("episode_picker.open").fields())
          .containsEntry("anime_id", frieren)
          .containsEntry("open_from", null);
    }

    @Test
    @DisplayName("케이스 40 — 허용값 다섯은 그대로, HOME·foo는 null이고 응답 본문은 일곱 경우가 같다")
    void readsOpenFrom() {
      List<String> values =
          List.of(
              "home", "anime_list", "guide_header", "guide_pager", "guide_banner", "HOME", "foo");
      List<String> bodies = new ArrayList<>();
      for (String value : values) {
        bodies.add(bodyOf(episodes().header(OPEN_FROM_HEADER, value).exchange()));
      }

      assertThat(events.of("episode_picker.open"))
          .extracting(event -> event.get("open_from"))
          .containsExactly(
              "home", "anime_list", "guide_header", "guide_pager", "guide_banner", null, null);
      assertThat(bodies).containsOnly(bodies.getFirst());
    }
  }

  @Nested
  @DisplayName("가이드 조회")
  class GuideView {

    @Test
    @DisplayName("케이스 41 — 블록 있는 화 200은 outcome=ok, season·episode는 요청값이다")
    void recordsOk() {
      publishThirdEpisode();

      assertThat(guide(1, 3).exchange()).hasStatusOk();

      assertThat(single("guide.view").fields())
          .containsEntry("anime_id", frieren)
          .containsEntry("season", 1)
          .containsEntry("episode", 3)
          .containsEntry("outcome", "ok");
    }

    @Test
    @DisplayName("케이스 42 — 게시 상한 너머 화와 노출 구성 없는 화는 outcome=not_yet이다")
    void recordsNotYet() {
      publishThirdEpisode();
      assertThat(guide(1, 10).exchange()).hasStatusOk();
      clearAnimeLayout(frieren);
      assertThat(guide(1, 3).exchange()).hasStatusOk();

      assertThat(events.of("guide.view"))
          .hasSize(2)
          .allSatisfy(event -> assertThat(event.get("outcome")).isEqualTo("not_yet"));
    }

    @Test
    @DisplayName("케이스 43 — 404 다섯 사유 모두 outcome=not_found이고 사유 칸이 없으며 404는 그대로다")
    void recordsNotFound() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 1, "episode-summary");
      List<MvcTestResult> results = new ArrayList<>();

      results.add(
          mvc.get()
              .uri("/v1/anime/{animeId}/guide", history.unknownAnimeId())
              .param("season", "1")
              .param("episode", "1")
              .param("lang", "ko")
              .exchange());
      jdbcTemplate.update("update anime set publish_status = 'closed' where id = ?", frieren);
      results.add(guide(1, 1).exchange());
      jdbcTemplate.update("update anime set publish_status = 'opened' where id = ?", frieren);
      long episodeId = history.episodeId(frieren, 1, 1);
      jdbcTemplate.update("update episode set publish_status = 'closed' where id = ?", episodeId);
      results.add(guide(1, 1).exchange());
      jdbcTemplate.update("update episode set publish_status = 'opened' where id = ?", episodeId);
      results.add(guide(9, 99).exchange());
      results.add(
          mvc.get()
              .uri("/v1/anime/{animeId}/guide", konosuba)
              .param("season", "1")
              .param("episode", "1")
              .param("lang", "ko")
              .exchange());

      assertThat(results).allSatisfy(result -> assertThat(result).hasStatus(404));
      assertThat(events.of("guide.view"))
          .hasSize(5)
          .allSatisfy(
              event ->
                  assertThat(event.fields())
                      .containsEntry("outcome", "not_found")
                      .doesNotContainKey("reason"));
    }

    @Test
    @DisplayName("케이스 44 — season=0 400은 사건이 없다")
    void recordsNothingOnBadRequest() {
      assertThat(guide(0, 1).exchange()).hasStatus(400);

      assertThat(events.all()).isEmpty();
    }

    @Test
    @DisplayName("케이스 45 — 진입 경로 허용값 여섯은 그대로, 나머지는 null이고 응답 본문은 모두 같다")
    void readsEntry() {
      publishThirdEpisode();
      List<String> values =
          new ArrayList<>(
              List.of(
                  "picker_list",
                  "picker_finder",
                  "pager_prev",
                  "pager_next",
                  "resume_redirect",
                  "login_return",
                  "PICKER_LIST",
                  " picker_list",
                  "foo"));
      values.add(null);
      List<String> bodies = new ArrayList<>();
      for (String value : values) {
        MockMvcRequestBuilder request = guide(1, 3);
        if (value != null) {
          request = request.header(ENTRY_HEADER, value);
        }
        bodies.add(bodyOf(request.exchange()));
      }

      assertThat(events.of("guide.view"))
          .extracting(event -> event.get("entry"))
          .containsExactly(
              "picker_list",
              "picker_finder",
              "pager_prev",
              "pager_next",
              "resume_redirect",
              "login_return",
              null,
              null,
              null,
              null);
      assertThat(bodies).containsOnly(bodies.getFirst());
    }
  }

  @Nested
  @DisplayName("진행도 선언")
  class Progress {

    @Test
    @DisplayName("케이스 49 — 204마다 한 건이고 같은 회차를 다시 선언해도 남는다")
    void recordsEveryDeclaration() {
      assertThat(declare(frieren, 1, 4)).hasStatus(204);
      tick();
      assertThat(declare(frieren, 1, 4)).hasStatus(204);

      assertThat(events.of("guide.progress_declare"))
          .hasSize(2)
          .allSatisfy(
              event ->
                  assertThat(event.fields())
                      .containsEntry("anime_id", frieren)
                      .containsEntry("season", 1)
                      .containsEntry("episode", 4)
                      .containsEntry("logged_in", true));
    }

    @Test
    @DisplayName("케이스 50 — 없는 회차 선언은 사건이 없다")
    void recordsNothingForMissingEpisode() {
      assertThat(declare(frieren, 9, 99).getResponse().getStatus()).isGreaterThanOrEqualTo(400);

      assertThat(events.of("guide.progress_declare")).isEmpty();
    }
  }
}
