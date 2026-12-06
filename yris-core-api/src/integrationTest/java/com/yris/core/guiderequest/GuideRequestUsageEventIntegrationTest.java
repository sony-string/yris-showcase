package com.yris.core.guiderequest;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import com.yris.core.testsupport.CapturedUsageEvents;
import com.yris.core.testsupport.CapturedUsageEvents.Event;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;

/** 가이드 요청·취소 이용 사건 — 회원·비회원 204마다 한 건, 실패는 없음. */
class GuideRequestUsageEventIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";

  @Autowired private StringRedisTemplate redisTemplate;

  private CapturedUsageEvents events;

  @BeforeEach
  void startCapture() {
    jdbcTemplate.update("delete from guide_request");
    Set<String> buckets = redisTemplate.keys("rl:*");
    if (!buckets.isEmpty()) {
      redisTemplate.delete(buckets);
    }
    events = CapturedUsageEvents.start();
  }

  @AfterEach
  void stopCapture() {
    events.close();
    jdbcTemplate.update("delete from guide_request");
  }

  @Test
  @DisplayName(
      "케이스 47 — 회원·비회원의 넣기·취소 204는 각각 guide/request·request_cancel, anime_id를 싣고 비회원은 logged_in=false다")
  void recordsRequestAndCancel() {
    String bearer = "Bearer " + session.accessToken();
    String visitorId = UUID.randomUUID().toString();

    assertThat(
            mvc.put()
                .uri("/v1/guide-requests/{id}", frieren)
                .header(HttpHeaders.AUTHORIZATION, bearer))
        .hasStatus(204);
    assertThat(
            mvc.delete()
                .uri("/v1/guide-requests/{id}", frieren)
                .header(HttpHeaders.AUTHORIZATION, bearer))
        .hasStatus(204);
    assertThat(
            mvc.put()
                .uri("/v1/visitors/guide-requests/{id}", konosuba)
                .header(VISITOR_HEADER, visitorId))
        .hasStatus(204);
    assertThat(
            mvc.delete()
                .uri("/v1/visitors/guide-requests/{id}", konosuba)
                .header(VISITOR_HEADER, visitorId))
        .hasStatus(204);

    List<Event> requests = events.of("guide.request");
    List<Event> cancels = events.of("guide.request_cancel");
    assertThat(requests).hasSize(2);
    assertThat(cancels).hasSize(2);
    assertThat(requests.get(0).fields())
        .containsEntry("anime_id", frieren)
        .containsEntry("logged_in", true);
    assertThat(cancels.get(0).fields())
        .containsEntry("anime_id", frieren)
        .containsEntry("logged_in", true);
    assertThat(requests.get(1).fields())
        .containsEntry("anime_id", konosuba)
        .containsEntry("logged_in", false)
        .containsEntry("visitor_id", visitorId)
        .containsEntry("visitor_source", "header");
    assertThat(cancels.get(1).fields())
        .containsEntry("anime_id", konosuba)
        .containsEntry("logged_in", false);
  }

  @Test
  @DisplayName("케이스 48 — 요청할 수 없는 작품 넣기는 사건이 없다")
  void recordsNothingForUnavailableAnime() {
    jdbcTemplate.update("update anime set publish_status = 'closed' where id = ?", konosuba);

    assertThat(
            mvc.put()
                .uri("/v1/guide-requests/{id}", konosuba)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken()))
        .hasStatus(404);
    assertThat(
            mvc.put()
                .uri("/v1/visitors/guide-requests/{id}", konosuba)
                .header(VISITOR_HEADER, UUID.randomUUID().toString()))
        .hasStatus(404);

    assertThat(events.of("guide.request")).isEmpty();
  }
}
