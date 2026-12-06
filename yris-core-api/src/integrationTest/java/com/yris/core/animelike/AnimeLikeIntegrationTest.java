package com.yris.core.animelike;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.animelike.service.AnimeLikeSnapshotJob;
import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 작품 좋아요 — 회원·비회원 넣기·취소·조회, 한도, 하루 스냅숏 (SPEC-FDH-401 §5 · §11 케이스 12~17 · 18 뒷부분).
 *
 * <p>한도는 가이드 요청 테스트처럼 운영 설정 값 그대로 본다.
 */
class AnimeLikeIntegrationTest extends AuthIntegrationTestSupport {

  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";

  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private AnimeLikeSnapshotJob snapshotJob;

  private long opened;
  private long other;
  private long closed;

  @BeforeEach
  void prepare() {
    jdbcTemplate.update("delete from anime_like");
    jdbcTemplate.update("delete from anime_like_daily_snapshot");
    ReadingHistoryTestData animeAxis = new ReadingHistoryTestData(jdbcTemplate);
    animeAxis.clean();
    opened = animeAxis.anime("공개작", 1, 1);
    other = animeAxis.anime("다른공개작", 1, 1);
    closed = animeAxis.anime("비공개작", 1, 1);
    jdbcTemplate.update("update anime set publish_status = 'closed' where id = ?", closed);
    Set<String> buckets = redisTemplate.keys("rl:*");
    if (!buckets.isEmpty()) {
      redisTemplate.delete(buckets);
    }
  }

  @Test
  @DisplayName("케이스 12 — 회원이 두 번 눌러도 한 줄이고 liked:true 다")
  void likesIdempotently() {
    String token = memberToken();

    assertThat(member(token, "PUT", opened)).hasStatus(204);
    assertThat(member(token, "PUT", opened)).hasStatus(204);

    assertThat(liked(member(token, "GET", opened))).isTrue();
    assertThat(rowCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("케이스 13 — 취소하면 liked:false 이고, 누르지 않은 작품을 취소해도 204 다")
  void unlikesIdempotently() {
    String token = memberToken();
    member(token, "PUT", opened);

    assertThat(member(token, "DELETE", opened)).hasStatus(204);
    assertThat(liked(member(token, "GET", opened))).isFalse();
    assertThat(member(token, "DELETE", other)).hasStatus(204);
    assertThat(rowCount()).isZero();
  }

  @Test
  @DisplayName("케이스 14 — 비회원으로 누른 뒤 같은 브라우저로 로그인하면 liked:false 다(옮기지 않는다)")
  void visitorLikesStayWithVisitor() {
    UUID visitor = UUID.randomUUID();
    Cookie cookie = new Cookie(VisitorCookies.NAME, visitor.toString());

    assertThat(mvc.put().uri("/v1/visitors/anime/{id}/like", opened).cookie(cookie).exchange())
        .hasStatus(204);
    assertThat(
            liked(mvc.get().uri("/v1/visitors/anime/{id}/like", opened).cookie(cookie).exchange()))
        .isTrue();

    MvcTestResult asMember =
        mvc.get()
            .uri("/v1/anime/{id}/like", opened)
            .headers(bearer(memberToken()))
            .cookie(cookie)
            .exchange();

    assertThat(liked(asMember)).isFalse();
    assertThat(
            jdbcTemplate.queryForList(
                "select visitor_id::text from anime_like where user_id is null", String.class))
        .containsExactly(visitor.toString());
  }

  @Test
  @DisplayName("케이스 15 — 없는 작품·목록에 없는 작품은 404 anime-not-found 다")
  void rejectsUnlistedAnime() {
    String token = memberToken();

    for (long animeId : List.of(999_999L, closed)) {
      MvcTestResult result = member(token, "PUT", animeId);
      assertThat(result).hasStatus(404);
      assertThat((String) JsonPath.read(bodyOf(result), "$.type")).isEqualTo("anime-not-found");
    }
    assertThat(member(token, "GET", closed)).hasStatus(404);
    assertThat(
            mvc.put()
                .uri("/v1/visitors/anime/{id}/like", closed)
                .header(VISITOR_HEADER, UUID.randomUUID().toString()))
        .hasStatus(404);
    assertThat(rowCount()).isZero();
  }

  @Test
  @DisplayName("회원 경로는 토큰이 없으면 401 이다")
  void memberPathRequiresAuthentication() {
    assertThat(mvc.get().uri("/v1/anime/{id}/like", opened)).hasStatus(401);
    assertThat(mvc.put().uri("/v1/anime/{id}/like", opened)).hasStatus(401);
  }

  @Test
  @DisplayName("케이스 16 — 비회원은 같은 IP 로 20번 뒤 21번째가 429 이고, 방문자 번호를 바꿔도 막힌다")
  void limitsVisitorsPerIp() {
    for (int attempt = 0; attempt < 20; attempt++) {
      assertThat(visitorPutFrom("203.0.113.41", opened)).hasStatus(204);
    }

    assertThat(visitorPutFrom("203.0.113.41", opened)).hasStatus(429);
    assertThat(visitorPutFrom("198.51.100.41", opened)).hasStatus(204);
  }

  @Test
  @DisplayName("케이스 17·18 — 하루 스냅숏은 두 번 돌아도 오늘 날짜 한 벌이고, 15일 전 줄은 지우고 7일 전 줄은 남긴다")
  void dailySnapshot() {
    for (int visitor = 0; visitor < 3; visitor++) {
      insertVisitorLike(opened);
    }
    insertVisitorLike(other);
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
    insertSnapshot(today.minusDays(15), opened, 9);
    insertSnapshot(today.minusDays(7), opened, 2);

    snapshotJob.takeSnapshot();
    insertVisitorLike(other);
    snapshotJob.takeSnapshot();

    assertThat(
            jdbcTemplate.queryForList(
                "select snapshot_date || '|' || anime_id || '|' || like_count"
                    + " from anime_like_daily_snapshot order by snapshot_date, anime_id",
                String.class))
        .containsExactly(
            today.minusDays(7) + "|" + opened + "|2",
            today + "|" + opened + "|3",
            today + "|" + other + "|1");
  }

  private String memberToken() {
    return authenticate(registeredSession()).accessToken();
  }

  private HttpHeaders bearer(String token) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return headers;
  }

  private MvcTestResult member(String token, String method, long animeId) {
    var request =
        switch (method) {
          case "GET" -> mvc.get();
          case "PUT" -> mvc.put();
          default -> mvc.delete();
        };
    return request.uri("/v1/anime/{id}/like", animeId).headers(bearer(token)).exchange();
  }

  private MvcTestResult visitorPutFrom(String ip, long animeId) {
    return mvc.put()
        .uri("/v1/visitors/anime/{id}/like", animeId)
        .header(VISITOR_HEADER, UUID.randomUUID().toString())
        .header("X-Forwarded-For", ip)
        .exchange();
  }

  private boolean liked(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return JsonPath.read(bodyOf(result), "$.liked");
  }

  private long rowCount() {
    return jdbcTemplate.queryForObject("select count(*) from anime_like", Long.class);
  }

  private void insertVisitorLike(long animeId) {
    jdbcTemplate.update(
        "insert into anime_like (anime_id, visitor_id) values (?, ?)", animeId, UUID.randomUUID());
  }

  private void insertSnapshot(LocalDate date, long animeId, int count) {
    jdbcTemplate.update(
        "insert into anime_like_daily_snapshot (snapshot_date, anime_id, like_count) values (?, ?, ?)",
        date,
        animeId,
        count);
  }
}
