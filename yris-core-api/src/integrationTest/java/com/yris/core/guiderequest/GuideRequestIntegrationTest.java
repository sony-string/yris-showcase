package com.yris.core.guiderequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.web.VisitorCookies;
import com.yris.core.guiderequest.service.GuideRequestPurgeJob;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import com.yris.core.support.ReadingHistoryTestData;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 가이드 요청 — 회원·비회원 넣기·취소·조회, 회원 요청 때 옮기기, 파기, 한도, 교차 출처 사전 요청.
 *
 * <p>한도는 운영 설정 값 그대로 본다. 숫자를 테스트에서 덮어쓰면 설정에 적힌 한도와 키 종류가 맞는지는 아무도 확인하지 않게 된다.
 */
class GuideRequestIntegrationTest extends AuthIntegrationTestSupport {

  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";
  private static final String MEMBER_PATH = "/v1/guide-requests";
  private static final String VISITOR_PATH = "/v1/visitors/guide-requests";

  @Autowired private StringRedisTemplate redisTemplate;
  @Autowired private GuideRequestPurgeJob purgeJob;

  private long opened;
  private long other;
  private long closed;

  @BeforeEach
  void prepareGuideRequestData() {
    jdbcTemplate.update("delete from guide_request");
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

  @Nested
  @DisplayName("회원")
  class Member {

    @Test
    @DisplayName("넣기를 두 번 해도 한 행이고, 목록은 작품 번호 오름차순이다")
    void placesIdempotently() {
      String token = memberToken();

      assertThat(memberPut(token, other)).hasStatus(204);
      assertThat(memberPut(token, opened)).hasStatus(204);
      assertThat(memberPut(token, opened)).hasStatus(204);

      assertThat(animeIds(mvc.get().uri(MEMBER_PATH).headers(bearer(token)).exchange()))
          .containsExactly(opened, other);
      assertThat(rowCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("취소는 행을 지우고, 없는 요청을 취소해도 204다")
    void withdrawsIdempotently() {
      String token = memberToken();
      memberPut(token, opened);

      assertThat(memberDelete(token, opened)).hasStatus(204);
      assertThat(memberDelete(token, opened)).hasStatus(204);

      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("없는 작품·공개되지 않은 작품은 404 anime-not-found 다")
    void rejectsUnpublishedAnime() {
      String token = memberToken();

      for (long animeId : List.of(closed, opened + 10_000)) {
        MvcTestResult result = memberPut(token, animeId);
        assertThat(result).hasStatus(404);
        assertThat(typeOf(result)).isEqualTo("anime-not-found");
      }
      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("토큰이 없으면 조회·넣기·취소가 전부 401 이고, 옮기기 엔드포인트는 없다")
    void requiresAuthentication() {
      assertThat(mvc.get().uri(MEMBER_PATH)).hasStatus(401);
      assertThat(mvc.put().uri(MEMBER_PATH + "/{id}", opened)).hasStatus(401);
      assertThat(mvc.delete().uri(MEMBER_PATH + "/{id}", opened)).hasStatus(401);
      assertThat(
              mvc.post()
                  .uri(MEMBER_PATH + "/merge")
                  .headers(bearer(memberToken()))
                  .header(VISITOR_HEADER, UUID.randomUUID().toString()))
          .hasStatus(405);
    }
  }

  @Nested
  @DisplayName("비회원")
  class Visitor {

    @Test
    @DisplayName("넣기·취소가 멱등이고, 대문자 번호도 같은 방문자로 접힌다")
    void placesAndWithdrawsIdempotently() {
      UUID visitor = UUID.randomUUID();
      String upper = visitor.toString().toUpperCase();

      assertThat(visitorPut(upper, opened)).hasStatus(204);
      assertThat(visitorPut(visitor.toString(), opened)).hasStatus(204);
      assertThat(visitorPut(visitor.toString(), other)).hasStatus(204);
      assertThat(animeIds(visitorGet(upper))).containsExactly(opened, other);
      assertThat(
              jdbcTemplate.queryForList(
                  "select distinct visitor_id::text from guide_request", String.class))
          .containsExactly(visitor.toString());

      assertThat(visitorDelete(upper, opened)).hasStatus(204);
      assertThat(visitorDelete(upper, opened)).hasStatus(204);
      assertThat(animeIds(visitorGet(visitor.toString()))).containsExactly(other);
    }

    @Test
    @DisplayName("공개되지 않은 작품은 404 anime-not-found 다")
    void rejectsUnpublishedAnime() {
      MvcTestResult result = visitorPut(UUID.randomUUID().toString(), closed);

      assertThat(result).hasStatus(404);
      assertThat(typeOf(result)).isEqualTo("anime-not-found");
    }

    @Test
    @DisplayName("케이스 16 — 쿠키의 번호로 넣고 조회한다")
    void usesCookieVisitorId() {
      UUID visitor = UUID.randomUUID();

      assertThat(
              mvc.put()
                  .uri(VISITOR_PATH + "/{id}", opened)
                  .cookie(visitorCookie(visitor))
                  .exchange())
          .hasStatus(204);

      assertThat(animeIds(mvc.get().uri(VISITOR_PATH).cookie(visitorCookie(visitor)).exchange()))
          .containsExactly(opened);
      assertThat(visitorIdsInTable()).containsExactly(visitor.toString());
    }

    @Test
    @DisplayName("케이스 9 — 쿠키와 헤더가 다르면 쿠키의 번호로 기록한다")
    void prefersCookieOverHeader() {
      UUID cookie = UUID.randomUUID();

      assertThat(
              mvc.put()
                  .uri(VISITOR_PATH + "/{id}", opened)
                  .cookie(visitorCookie(cookie))
                  .header(VISITOR_HEADER, UUID.randomUUID().toString())
                  .exchange())
          .hasStatus(204);

      assertThat(visitorIdsInTable()).containsExactly(cookie.toString());
    }

    @Test
    @DisplayName("케이스 18 ① — 쿠키와 다른 예전 번호가 헤더로 오면 그 번호의 요청을 쿠키 번호로 넘겨받고, 겹친 작품은 한 행만 남기며 다시 불러도 같다")
    void listHandsOverPreviousVisitorRows() {
      UUID previous = UUID.randomUUID();
      UUID current = UUID.randomUUID();
      visitorPut(previous.toString(), opened);
      visitorPut(previous.toString(), other);
      visitorPutWithCookie(current, opened);

      for (int call = 0; call < 2; call++) {
        MvcTestResult result =
            mvc.get()
                .uri(VISITOR_PATH)
                .cookie(visitorCookie(current))
                .header(VISITOR_HEADER, previous.toString())
                .exchange();

        assertThat(result).hasStatusOk();
        assertThat(animeIds(result)).containsExactly(opened, other);
        assertThat(visitorIdsInTable()).containsExactly(current.toString());
        assertThat(rowCount()).isEqualTo(2);
      }
    }

    @Test
    @DisplayName("케이스 18 ② — 넣기·취소도 처리 전에 예전 번호의 요청을 넘겨받는다")
    void placeAndWithdrawHandOverPreviousVisitorRows() {
      UUID previous = UUID.randomUUID();
      UUID current = UUID.randomUUID();
      visitorPut(previous.toString(), opened);

      assertThat(
              mvc.delete()
                  .uri(VISITOR_PATH + "/{id}", other)
                  .cookie(visitorCookie(current))
                  .header(VISITOR_HEADER, previous.toString())
                  .exchange())
          .hasStatus(204);

      assertThat(visitorIdsInTable()).containsExactly(current.toString());
      assertThat(animeIds(visitorGetWithCookie(current))).containsExactly(opened);
    }

    @Test
    @DisplayName("케이스 16 — 번호가 없거나 형식이 틀려도 400 이 아니라 필터가 정한 새 번호로 처리한다")
    void acceptsMissingOrMalformedVisitorId() {
      List<MvcTestResult> results =
          List.of(
              mvc.get().uri(VISITOR_PATH).exchange(),
              visitorGet("not-a-uuid"),
              visitorPut("1-2-3-4-5", opened),
              visitorDelete("", opened));

      assertThat(results.stream().map(result -> result.getResponse().getStatus()))
          .containsExactly(200, 200, 204, 204);
      String issued = results.get(2).getResponse().getHeader(VISITOR_HEADER);
      assertThat(visitorIdsInTable()).containsExactly(issued);
    }
  }

  @Nested
  @DisplayName("회원 요청 때 옮기기")
  class Merge {

    @Test
    @DisplayName("케이스 17 — 회원 목록 조회가 처리 전에 그 쿠키의 비회원 요청을 옮기고, 다시 불러도 같다")
    void listAdoptsVisitorRowsIdempotently() {
      String token = memberToken();
      UUID visitor = UUID.randomUUID();
      visitorPutWithCookie(visitor, opened);
      visitorPutWithCookie(visitor, other);

      for (int call = 0; call < 2; call++) {
        MvcTestResult result =
            mvc.get()
                .uri(MEMBER_PATH)
                .headers(bearer(token))
                .cookie(visitorCookie(visitor))
                .exchange();

        assertThat(result).hasStatusOk();
        assertThat(animeIds(result)).containsExactly(opened, other);
        assertThat(visitorRowCount()).isZero();
      }
    }

    @Test
    @DisplayName("케이스 17 — 회원 넣기·취소도 처리 전에 옮긴다")
    void placeAndWithdrawAdoptVisitorRows() {
      String token = memberToken();
      UUID first = UUID.randomUUID();
      visitorPutWithCookie(first, opened);

      assertThat(
              mvc.put()
                  .uri(MEMBER_PATH + "/{id}", other)
                  .headers(bearer(token))
                  .cookie(visitorCookie(first))
                  .exchange())
          .hasStatus(204);
      assertThat(visitorRowCount()).isZero();

      UUID second = UUID.randomUUID();
      visitorPutWithCookie(second, opened);
      // 옮긴 뒤에 취소한다 — 옮겨진 opened 요청이 지워지고 other 만 남는다.
      assertThat(
              mvc.delete()
                  .uri(MEMBER_PATH + "/{id}", opened)
                  .headers(bearer(token))
                  .cookie(visitorCookie(second))
                  .exchange())
          .hasStatus(204);
      assertThat(visitorRowCount()).isZero();
      assertThat(animeIds(mvc.get().uri(MEMBER_PATH).headers(bearer(token)).exchange()))
          .containsExactly(other);
    }

    @Test
    @DisplayName("케이스 18 ③ — 쿠키와 다른 예전 번호가 헤더로 오면 두 번호의 비회원 요청을 모두 옮긴다")
    void adoptsPreviousVisitorRowsToo() {
      String token = memberToken();
      UUID previous = UUID.randomUUID();
      UUID current = UUID.randomUUID();
      visitorPut(previous.toString(), opened);
      visitorPutWithCookie(current, other);

      MvcTestResult result =
          mvc.get()
              .uri(MEMBER_PATH)
              .headers(bearer(token))
              .cookie(visitorCookie(current))
              .header(VISITOR_HEADER, previous.toString())
              .exchange();

      assertThat(animeIds(result)).containsExactly(opened, other);
      assertThat(visitorRowCount()).isZero();
    }

    @Test
    @DisplayName("회원이 이미 요청한 작품의 방문자 행은 지우고 나머지는 원래 요청 시각 그대로 옮긴다")
    void movesVisitorRowsAndDropsDuplicates() {
      String token = memberToken();
      UUID visitor = UUID.randomUUID();
      memberPut(token, opened);
      visitorPut(visitor.toString(), opened);
      visitorPut(visitor.toString(), other);
      Instant visitorRequestedAt = createdAtOfVisitorRow(visitor, other);

      MvcTestResult result =
          mvc.get()
              .uri(MEMBER_PATH)
              .headers(bearer(token))
              .header(VISITOR_HEADER, visitor.toString())
              .exchange();

      assertThat(animeIds(result)).containsExactly(opened, other);
      assertThat(rowCount()).isEqualTo(2);
      assertThat(visitorRowCount()).isZero();
      assertThat(
              jdbcTemplate.queryForObject(
                  "select created_at from guide_request where anime_id = ?",
                  OffsetDateTime.class,
                  other))
          .isEqualTo(OffsetDateTime.ofInstant(visitorRequestedAt, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("케이스 14 — 회원 목록 응답과 로그아웃 어디서도 방문자 쿠키를 지우지 않는다")
    void neverExpiresVisitorCookie() {
      String refreshToken = registeredSession();
      Session session = authenticate(refreshToken);
      Cookie visitor = visitorCookie(UUID.randomUUID());

      MvcTestResult list =
          mvc.get()
              .uri(MEMBER_PATH)
              .headers(bearer(session.accessToken()))
              .cookie(visitor)
              .exchange();
      MvcTestResult logout =
          mvc.post()
              .uri("/auth/logout")
              .cookie(new Cookie(AuthCookies.REFRESH_TOKEN, session.refreshToken()), visitor)
              .exchange();

      assertThat(list).hasStatusOk();
      for (MvcTestResult result : List.of(list, logout)) {
        assertThat(result.getResponse().getHeaders(HttpHeaders.SET_COOKIE))
            .noneMatch(value -> value.startsWith(VisitorCookies.NAME + "="));
      }
    }
  }

  @Nested
  @DisplayName("저장 규칙")
  class Storage {

    @Test
    @DisplayName("회원 칸과 방문자 칸이 둘 다 비거나 둘 다 차면 DB 가 거부한다")
    void enforcesExactlyOneRequester() {
      long userId = insertUser();

      assertThatThrownBy(
              () -> jdbcTemplate.update("insert into guide_request (anime_id) values (?)", opened))
          .isInstanceOf(DataIntegrityViolationException.class)
          .hasMessageContaining("ck_guide_request_requester");
      assertThatThrownBy(
              () ->
                  jdbcTemplate.update(
                      "insert into guide_request (anime_id, user_id, visitor_id) values (?, ?, ?)",
                      opened,
                      userId,
                      UUID.randomUUID()))
          .isInstanceOf(DataIntegrityViolationException.class)
          .hasMessageContaining("ck_guide_request_requester");
    }

    @Test
    @DisplayName("계정 행이 물리 삭제되면 그 회원의 요청도 함께 지워진다")
    void cascadesOnUserPurge() {
      long userId = insertUser();
      jdbcTemplate.update(
          "insert into guide_request (anime_id, user_id) values (?, ?)", opened, userId);

      jdbcTemplate.update("delete from users where id = ?", userId);

      assertThat(rowCount()).isZero();
    }

    @Test
    @DisplayName("파기 잡은 보존 기간이 지난 비회원 행만 지운다")
    void purgesOnlyExpiredVisitorRows() {
      long userId = insertUser();
      Instant expired = Instant.now().minus(Duration.ofDays(367));
      Instant recent = Instant.now().minus(Duration.ofDays(363));
      insertRow(opened, null, UUID.randomUUID(), expired);
      UUID kept = UUID.randomUUID();
      insertRow(other, null, kept, recent);
      insertRow(opened, userId, null, expired);

      purgeJob.purgeExpiredVisitorRequests();

      assertThat(
              jdbcTemplate.queryForList(
                  "select coalesce(visitor_id::text, 'member') from guide_request order by id",
                  String.class))
          .containsExactly(kept.toString(), "member");
    }
  }

  @Nested
  @DisplayName("요청 한도")
  class RateLimit {

    @Test
    @DisplayName("회원은 계정마다 30회 뒤 429 rate-limited 이고, 같은 IP 의 다른 계정은 막히지 않는다")
    void limitsMembersPerAccount() {
      String first = memberToken();
      GoogleOAuthStub.profile("google-sub-second", "두번째", "second@yris.live", null);
      String second = memberToken();

      for (int attempt = 0; attempt < 30; attempt++) {
        MvcTestResult result =
            attempt % 2 == 0 ? memberPut(first, opened) : memberDelete(first, opened);
        assertThat(result).hasStatus(204);
      }
      MvcTestResult blocked = memberPut(first, opened);

      assertThat(blocked).hasStatus(429);
      assertThat(typeOf(blocked)).isEqualTo("rate-limited");
      assertThat(blocked.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotNull();
      assertThat(memberPut(second, opened)).hasStatus(204);
      // 조회에는 한도가 없다.
      assertThat(mvc.get().uri(MEMBER_PATH).headers(bearer(first))).hasStatusOk();
    }

    @Test
    @DisplayName("비회원은 IP 마다 20회 뒤 429 rate-limited 이고, 방문자 번호를 바꿔도 같은 IP 면 막힌다")
    void limitsVisitorsPerIp() {
      for (int attempt = 0; attempt < 20; attempt++) {
        assertThat(visitorPutFrom("203.0.113.40", UUID.randomUUID(), opened)).hasStatus(204);
      }
      MvcTestResult blocked = visitorPutFrom("203.0.113.40", UUID.randomUUID(), opened);

      assertThat(blocked).hasStatus(429);
      assertThat(typeOf(blocked)).isEqualTo("rate-limited");
      assertThat(visitorPutFrom("198.51.100.40", UUID.randomUUID(), opened)).hasStatus(204);
    }
  }

  @Test
  @DisplayName("교차 출처 사전 요청이 방문자 번호 헤더를 허용한다")
  void preflightAllowsVisitorHeader() {
    MvcTestResult result =
        mvc.options()
            .uri(VISITOR_PATH + "/{id}", opened)
            .header(HttpHeaders.ORIGIN, "http://localhost:5173")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PUT")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, VISITOR_HEADER)
            .exchange();

    assertThat(result).hasStatusOk();
    assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS))
        .containsIgnoringCase(VISITOR_HEADER);
    assertThat(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN))
        .isEqualTo("http://localhost:5173");
  }

  private String memberToken() {
    return authenticate(registeredSession()).accessToken();
  }

  private HttpHeaders bearer(String token) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return headers;
  }

  private MvcTestResult memberPut(String token, long animeId) {
    return mvc.put().uri(MEMBER_PATH + "/{id}", animeId).headers(bearer(token)).exchange();
  }

  private MvcTestResult memberDelete(String token, long animeId) {
    return mvc.delete().uri(MEMBER_PATH + "/{id}", animeId).headers(bearer(token)).exchange();
  }

  private Cookie visitorCookie(UUID visitorId) {
    return new Cookie(VisitorCookies.NAME, visitorId.toString());
  }

  private void visitorPutWithCookie(UUID visitorId, long animeId) {
    assertThat(
            mvc.put()
                .uri(VISITOR_PATH + "/{id}", animeId)
                .cookie(visitorCookie(visitorId))
                .exchange())
        .hasStatus(204);
  }

  private MvcTestResult visitorGetWithCookie(UUID visitorId) {
    return mvc.get().uri(VISITOR_PATH).cookie(visitorCookie(visitorId)).exchange();
  }

  private List<String> visitorIdsInTable() {
    return jdbcTemplate.queryForList(
        "select distinct visitor_id::text from guide_request where visitor_id is not null",
        String.class);
  }

  private long visitorRowCount() {
    return jdbcTemplate.queryForObject(
        "select count(*) from guide_request where visitor_id is not null", Long.class);
  }

  private MvcTestResult visitorGet(String visitorId) {
    return mvc.get().uri(VISITOR_PATH).header(VISITOR_HEADER, visitorId).exchange();
  }

  private MvcTestResult visitorPut(String visitorId, long animeId) {
    return visitor(mvc.put().uri(VISITOR_PATH + "/{id}", animeId), visitorId).exchange();
  }

  private MvcTestResult visitorDelete(String visitorId, long animeId) {
    return visitor(mvc.delete().uri(VISITOR_PATH + "/{id}", animeId), visitorId).exchange();
  }

  private MvcTestResult visitorPutFrom(String ip, UUID visitorId, long animeId) {
    return mvc.put()
        .uri(VISITOR_PATH + "/{id}", animeId)
        .header(VISITOR_HEADER, visitorId.toString())
        .header("X-Forwarded-For", ip)
        .exchange();
  }

  private MockMvcRequestBuilder visitor(MockMvcRequestBuilder request, String visitorId) {
    return request.header(VISITOR_HEADER, visitorId);
  }

  private List<Long> animeIds(MvcTestResult result) {
    List<Number> ids = JsonPath.read(bodyOf(result), "$.animeIds");
    return ids.stream().map(Number::longValue).toList();
  }

  private String typeOf(MvcTestResult result) {
    return JsonPath.read(bodyOf(result), "$.type");
  }

  private long rowCount() {
    return jdbcTemplate.queryForObject("select count(*) from guide_request", Long.class);
  }

  private Instant createdAtOfVisitorRow(UUID visitorId, long animeId) {
    return jdbcTemplate
        .queryForObject(
            "select created_at from guide_request where visitor_id = ? and anime_id = ?",
            OffsetDateTime.class,
            visitorId,
            animeId)
        .toInstant();
  }

  private long insertUser() {
    return jdbcTemplate.queryForObject(
        """
        insert into users (uid, name, created_at, updated_at)
        values (?, '회원', now(), now()) returning id
        """,
        Long.class,
        UUID.randomUUID());
  }

  private void insertRow(long animeId, Long userId, UUID visitorId, Instant createdAt) {
    jdbcTemplate.update(
        "insert into guide_request (anime_id, user_id, visitor_id, created_at) values (?, ?, ?, ?)",
        animeId,
        userId,
        visitorId,
        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC));
  }
}
