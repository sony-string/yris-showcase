package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.ponyoMovie;
import static com.yris.admin.cowatch.CowatchFixtures.show;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.cowatch.dto.interdomain.command.ChangeAutoRefreshCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchHistoryQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchHistoryPageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.service.CowatchAuditActions;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 정기 갱신 — 켜고 끄기(#33)·목록 거르기와 칸·이력(SPEC §4 케이스 218~225 중 통합 층, SD-40). */
class CowatchAutoRefreshIT extends CowatchIntegrationTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  @Test
  @DisplayName(
      "케이스 218 — 꺼진 프리렌에 true → false를 보내면 200 result.autoRefresh 참 → 거짓, 수집 기록·실패·회차·공개 그대로, 이력 on → off(detail null)")
  void turnsOnAndOff() throws Exception {
    long titleId = fixtures.createTitle(frierenShow(3));
    publish(titleId, true);
    Map<String, Object> before = fixtures.titleRow(titleId);
    long episodes = liveEpisodes(titleId);
    long auditBefore = auditCount();

    JsonNode on = putAutoRefresh(titleId, "{\"autoRefresh\": true}");
    assertThat(on.path("result").path("autoRefresh").asBoolean()).isTrue();
    assertThat(on.path("result").path("cowatchTitleId").asLong()).isEqualTo(titleId);
    assertThat(fixtures.titleRow(titleId).get("auto_refresh")).isEqualTo(true);

    JsonNode off = putAutoRefresh(titleId, "{\"autoRefresh\": false}");
    assertThat(off.path("result").path("autoRefresh").asBoolean()).isFalse();

    Map<String, Object> after = fixtures.titleRow(titleId);
    assertThat(after.get("auto_refresh")).isEqualTo(false);
    for (String column :
        List.of(
            "last_collected_at",
            "last_collected_by",
            "last_error_stage",
            "last_error_code",
            "last_error_message",
            "published")) {
      assertThat(after.get(column)).as(column).isEqualTo(before.get(column));
    }
    assertThat(liveEpisodes(titleId)).isEqualTo(episodes);
    assertThat(auditCount()).isEqualTo(auditBefore + 2);
    assertThat(
            adminDb
                .sql(
                    """
                    SELECT action || ' ' || coalesce(detail::text, 'null')
                      FROM admin_audit_log
                     WHERE target_type = 'cowatch_title' AND action LIKE 'cowatch_title.auto_refresh%'
                     ORDER BY id
                    """)
                .query(String.class)
                .list())
        .containsExactly(
            "cowatch_title.auto_refresh_on null", "cowatch_title.auto_refresh_off null");
  }

  @Test
  @DisplayName("케이스 219 — 켠 작품에 true, 끈 작품에 false는 200이고 updated_at 그대로, 이력 없음")
  void skipsSameValue() {
    long on = fixtures.createTitle(frierenShow(2));
    long off = fixtures.createTitle(show(2L, "끈 작품", episodes(1)));
    autoRefresh(on, true);
    Object onUpdatedAt = fixtures.titleRow(on).get("updated_at");
    Object offUpdatedAt = fixtures.titleRow(off).get("updated_at");
    long auditBefore = auditCount();
    testClock().setInstant(NOW.plusSeconds(60));

    assertThat(autoRefresh(on, true).autoRefresh()).isTrue();
    assertThat(autoRefresh(off, false).autoRefresh()).isFalse();

    assertThat(fixtures.titleRow(on).get("updated_at")).isEqualTo(onUpdatedAt);
    assertThat(fixtures.titleRow(off).get("updated_at")).isEqualTo(offUpdatedAt);
    assertThat(auditCount()).isEqualTo(auditBefore);
  }

  @Test
  @DisplayName("케이스 220 — 영화 포뇨와 수집 실패 작품도 켜기 200, 실패 작품은 status FAILED·lastError 그대로")
  void acceptsMovieAndFailedTitle() {
    long movie = fixtures.createMovie(ponyoMovie(100));
    long failed = fixtures.createTitle(frierenShow(2));
    // 넷플릭스 실패는 작품×OTT 상태 행에 남는다(SPEC-FDH-409-admin §5.4) — 붙은 OTT의 오류만 센다.
    fixtures.attach(failed, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 2)), "WIKIDATA");
    fixtures.reportFailure(failed, "netflix-changed", null, FRIEREN_NETFLIX);

    assertThat(autoRefresh(movie, true).autoRefresh()).isTrue();
    CowatchTitleResult result = autoRefresh(failed, true);

    assertThat(result.autoRefresh()).isTrue();
    assertThat(result.status()).isEqualTo("FAILED");
    assertThat(result.ottStatus().getFirst().lastError().stage()).isEqualTo("NETFLIX");
    assertThat(result.ottStatus().getFirst().lastError().code()).isEqualTo("netflix-changed");
    assertThat(fixtures.ottStatusRow(failed, "NETFLIX").get("last_error_code"))
        .isEqualTo("netflix-changed");
  }

  @Test
  @DisplayName(
      "케이스 222 — 셋 중 둘을 켜면 autoRefresh=true는 최근 추가 순 둘·false는 하나·생략은 셋, 항목 autoRefresh와 뗀 작품을 뺀 netflixTitleCount")
  void filtersListByAutoRefresh() throws Exception {
    long first = fixtures.createTitle(frierenShow(4));
    fixtures.attach(first, netflix(FRIEREN_NETFLIX, "넷플릭스", videos(1, 2)), "WIKIDATA");
    fixtures.attach(first, netflix(81_726_715L, "넷플릭스", videos(3, 4)), "MANUAL");
    titleService.detach(new DetachNetflixTitleCommand(first, 81_726_715L, ACTOR));
    long second = fixtures.createTitle(show(2L, "끈 작품", episodes(1)));
    long third = fixtures.createTitle(show(3L, "켠 작품", episodes(1)));
    setCreatedAt(first, "2026-09-29T03:00:00Z");
    setCreatedAt(second, "2026-09-29T03:00:01Z");
    setCreatedAt(third, "2026-09-29T03:00:02Z");
    autoRefresh(first, true);
    autoRefresh(third, true);

    JsonNode on = list("?autoRefresh=true");
    assertThat(on.path("items").valueStream().map(item -> item.path("cowatchTitleId").asLong()))
        .containsExactly(third, first);
    assertThat(on.path("totalCount").asLong()).isEqualTo(2);
    JsonNode firstItem = on.path("items").get(1);
    assertThat(firstItem.path("autoRefresh").asBoolean()).isTrue();
    assertThat(firstItem.path("netflixTitleCount").asLong()).as("뗀 넷플릭스 작품은 빼고 센다").isEqualTo(1);
    assertThat(on.path("items").get(0).path("netflixTitleCount").asLong()).isZero();

    JsonNode off = list("?autoRefresh=false");
    assertThat(off.path("items").valueStream().map(item -> item.path("cowatchTitleId").asLong()))
        .containsExactly(second);
    assertThat(off.path("totalCount").asLong()).isEqualTo(1);
    assertThat(off.path("items").get(0).path("autoRefresh").asBoolean()).isFalse();

    JsonNode all = list("");
    assertThat(all.path("totalCount").asLong()).isEqualTo(3);
    assertThat(all.path("items").valueStream().map(item -> item.path("cowatchTitleId").asLong()))
        .containsExactly(third, second, first);
  }

  @Test
  @DisplayName("케이스 224 — 작품 추가 결과의 autoRefresh는 거짓이다")
  void newTitleStartsOff() {
    fixtures.stubShow(frierenShow(2));
    CowatchTitleResult created =
        collectService.create(
            new CreateCowatchTitleCommand(
                JsonNodeFactory.instance.numberNode(frierenShow(2).tmdbId()), null, ACTOR));

    assertThat(created.autoRefresh()).isFalse();
    assertThat(fixtures.titleRow(created.cowatchTitleId()).get("auto_refresh")).isEqualTo(false);
  }

  @Test
  @DisplayName("케이스 225 — 이력 action 거르기가 auto_refresh_on·auto_refresh_off를 받고 그 줄만 준다")
  void filtersHistoryByAutoRefreshActions() {
    long titleId = fixtures.createTitle(frierenShow(2));
    autoRefresh(titleId, true);
    autoRefresh(titleId, false);

    for (String action :
        List.of(CowatchAuditActions.AUTO_REFRESH_ON, CowatchAuditActions.AUTO_REFRESH_OFF)) {
      CowatchHistoryPageResult page =
          historyService.page(new CowatchHistoryQuery(String.valueOf(titleId), action, null, null));
      assertThat(page.items())
          .as(action)
          .singleElement()
          .extracting(CowatchHistoryPageResult.Item::action)
          .isEqualTo(action);
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private CowatchTitleResult autoRefresh(long titleId, boolean value) {
    return titleService.changeAutoRefresh(
        new ChangeAutoRefreshCommand(titleId, BooleanNode.valueOf(value), ACTOR));
  }

  private void publish(long titleId, boolean published) {
    titleService.changePublication(
        new ChangePublicationCommand(titleId, BooleanNode.valueOf(published), ACTOR));
  }

  private JsonNode putAutoRefresh(long titleId, String body) throws Exception {
    MvcTestResult result =
        mvc.put()
            .uri("/v1/cowatch-titles/{id}/auto-refresh", titleId)
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)
            .exchange();
    assertThat(result).hasStatusOk();
    return MAPPER.readTree(result.getResponse().getContentAsString());
  }

  private JsonNode list(String query) throws Exception {
    MvcTestResult result =
        mvc.get().uri("/v1/cowatch-titles" + query).session(session()).exchange();
    assertThat(result).hasStatusOk();
    return MAPPER.readTree(result.getResponse().getContentAsString());
  }

  private long liveEpisodes(long titleId) {
    return cowatchDb
        .sql(
            "SELECT count(*) FROM cowatch_episode WHERE cowatch_title_id = :id AND deleted_at IS NULL")
        .param("id", titleId)
        .query(Long.class)
        .single();
  }

  private void setCreatedAt(long titleId, String at) {
    fixtures.execute(
        "UPDATE cowatch_title SET created_at = CAST(:at AS timestamptz) WHERE id = :id",
        Map.of("id", titleId, "at", at));
  }

  private static List<ShowEpisode> episodes(int count) {
    return IntStream.rangeClosed(1, count)
        .mapToObj(n -> CowatchFixtures.episode(1, n, LocalDate.of(2024, 1, 1).plusWeeks(n - 1), 24))
        .toList();
  }
}
