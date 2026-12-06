package com.yris.core.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 쿠루미 이벤트 훈수 댓글 — 실제 필터(인증·방문자 번호)·DB·Redis 를 거친 쓰기·목록·지우기·신고.
 *
 * <p>30초 한도는 운영 값 그대로 본다. 케이스마다 한도 키를 지우고, 여러 댓글이 필요한 케이스는 사람(방문자 번호·계정)을 바꿔 쓴다.
 */
class KurumiCommentIntegrationTest extends AuthIntegrationTestSupport {

  private static final String PATH = "/v1/events/kurumi/comments";
  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";

  @Autowired private StringRedisTemplate redisTemplate;

  @BeforeEach
  void prepareCommentData() {
    jdbcTemplate.update("delete from event_kurumi_comment");
    Set<String> keys = redisTemplate.keys("event:kurumi:*");
    if (!keys.isEmpty()) {
      redisTemplate.delete(keys);
    }
  }

  @Nested
  @DisplayName("쓰기")
  class Post {

    @Test
    @DisplayName("비회원은 방문자 번호 헤더와 입력한 이름으로 쓰고, 코드는 null·mine 은 false 다")
    void postsAsGuest() {
      MvcTestResult result = guestPost(UUID.randomUUID(), "  존버는 승리한다 ", " 지나가던 ");

      assertThat(result).hasStatusOk();
      assertThat(text(result, "$.authorType")).isEqualTo("GUEST");
      assertThat(text(result, "$.authorName")).isEqualTo("지나가던");
      assertThat((Object) read(result, "$.authorCode")).isNull();
      assertThat(text(result, "$.content")).isEqualTo("존버는 승리한다");
      assertThat((Boolean) read(result, "$.mine")).isFalse();
      assertThat((String) read(result, "$.createdAt")).matches("\\d{4}-\\d{2}-\\d{2}T[\\d:]{8}Z");
      assertThat(
              jdbcTemplate.queryForList(
                  "select guest_name from event_kurumi_comment where user_id is null",
                  String.class))
          .containsExactly("지나가던");
    }

    @Test
    @DisplayName("비회원은 쿠키의 방문자 번호로도 쓴다")
    void postsAsGuestWithCookie() {
      MvcTestResult result =
          mvc.post()
              .uri(PATH)
              .cookie(new Cookie(VisitorCookies.NAME, UUID.randomUUID().toString()))
              .contentType(MediaType.APPLICATION_JSON)
              .content(body("쿠키로 쓴다", "쿠키손님"))
              .exchange();

      assertThat(result).hasStatusOk();
    }

    @Test
    @DisplayName("회원은 지금 닉네임과 6자리 코드로 보이고 mine 은 true 다. 보낸 이름은 무시한다")
    void postsAsMemberWithCurrentNickname() {
      String token = memberToken();

      MvcTestResult result = memberPost(token, "손절은 빠를수록 좋아", "무시될이름");

      assertThat(result).hasStatusOk();
      long id = ((Number) read(result, "$.id")).longValue();
      assertThat(text(result, "$.authorType")).isEqualTo("MEMBER");
      assertThat(text(result, "$.authorName")).isEqualTo(nicknameOf(id));
      assertThat(text(result, "$.authorCode")).isEqualTo("%06d".formatted(nicknameCodeOf(id)));
      assertThat((Boolean) read(result, "$.mine")).isTrue();
      assertThat(
              jdbcTemplate.queryForObject(
                  "select guest_name from event_kurumi_comment where id = ?", String.class, id))
          .isNull();
    }

    @Test
    @DisplayName("본문이 300자를 넘거나 비회원 이름이 없거나 짧으면 400 invalid-request 이고, 한도를 쓰지 않는다")
    void rejectsInvalidBodiesWithoutSpendingCooldown() {
      UUID visitor = UUID.randomUUID();
      String token = memberToken();

      assertBadRequest(guestPost(visitor, "가".repeat(301), "지나가던"));
      assertBadRequest(guestPost(visitor, "존버", null));
      assertBadRequest(guestPost(visitor, "존버", " 가 "));
      assertBadRequest(memberPost(token, "   ", null));

      assertThat(guestPost(visitor, "가".repeat(300), "지나가던")).hasStatusOk();
      assertThat(memberPost(token, "이제 된다", null)).hasStatusOk();
    }

    @Test
    @DisplayName("게임 결과를 실으면 두 칸에 남고 응답·목록에 그대로 실린다. 결과 없이 쓴 댓글의 result 는 null 이다")
    void storesGameResult() {
      String token = memberToken();
      MvcTestResult trade =
          guestPostWithResult(
              UUID.randomUUID(), "물타기 금지", "지나가던", "TRADE", "r.1000.172.21040000.nfpGod");
      MvcTestResult quiz =
          request(
                  mvc.post().uri(PATH).headers(bearer(token)),
                  bodyWithResult("굿즈 앞에서 멈춤", null, "QUIZ", "mochiko"))
              .exchange();
      long plainId = idOf(guestPost(UUID.randomUUID(), "그냥 훈수", "구경꾼"));

      assertThat(trade).hasStatusOk();
      assertThat(text(trade, "$.result.game")).isEqualTo("TRADE");
      assertThat(text(trade, "$.result.code")).isEqualTo("r.1000.172.21040000.nfpGod");
      assertThat(quiz).hasStatusOk();
      assertThat(text(quiz, "$.result.game")).isEqualTo("QUIZ");
      assertThat(
              jdbcTemplate.queryForList(
                  "select result_game || ':' || result_code from event_kurumi_comment"
                      + " where result_game is not null order by id",
                  String.class))
          .containsExactly("TRADE:r.1000.172.21040000.nfpGod", "QUIZ:mochiko");

      MvcTestResult list = mvc.get().uri(PATH).exchange();
      assertThat(itemIds(list)).containsExactly(plainId, idOf(quiz), idOf(trade));
      assertThat((Object) read(list, "$.items[0].result")).isNull();
      assertThat(text(list, "$.items[1].result.code")).isEqualTo("mochiko");
      assertThat(text(list, "$.items[2].result.game")).isEqualTo("TRADE");
    }

    @Test
    @DisplayName("모르는 게임이나 형식이 아닌 결과 코드는 400 invalid-request 이고, 한도를 쓰지 않는다")
    void rejectsInvalidGameResultWithoutSpendingCooldown() {
      UUID visitor = UUID.randomUUID();

      assertBadRequest(guestPostWithResult(visitor, "존버", "지나가던", "SLOT", "x"));
      assertBadRequest(guestPostWithResult(visitor, "존버", "지나가던", "QUIZ", "모치코"));
      assertBadRequest(guestPostWithResult(visitor, "존버", "지나가던", "QUIZ", "a".repeat(65)));

      assertThat(guestPostWithResult(visitor, "존버", "지나가던", "QUIZ", "mochiko")).hasStatusOk();
      assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Bearer 를 실었는데 토큰이 무효면 비회원으로 쓰지 않고 401 unauthenticated 다")
    void rejectsInvalidBearer() {
      MvcTestResult result =
          request(mvc.post().uri(PATH).headers(bearer("not-a-token")), body("존버", "지나가던"))
              .header(VISITOR_HEADER, UUID.randomUUID().toString())
              .exchange();

      assertThat(result).hasStatus(401);
      assertThat(typeOf(result)).isEqualTo("unauthenticated");
      assertThat(commentCount()).isZero();
    }
  }

  @Nested
  @DisplayName("30초 한도")
  class Cooldown {

    @Test
    @DisplayName("회원은 계정마다 30초에 1개 — 두 번째는 429 rate-limited 와 Retry-After 이고, 다른 회원은 막히지 않는다")
    void limitsMemberPerAccount() {
      String first = memberToken();
      String second = memberToken("google-sub-kurumi-2");
      assertThat(memberPost(first, "첫 훈수", null)).hasStatusOk();

      MvcTestResult blocked = memberPost(first, "또 훈수", null);

      assertThat(blocked).hasStatus(429);
      assertThat(typeOf(blocked)).isEqualTo("rate-limited");
      assertThat(Long.parseLong(blocked.getResponse().getHeader(HttpHeaders.RETRY_AFTER)))
          .isBetween(1L, 30L);
      assertThat(memberPost(second, "다른 회원", null)).hasStatusOk();
      assertThat(commentCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("비회원은 방문자 번호마다 30초에 1개 — 이름을 바꿔도 막히고, 다른 번호는 막히지 않는다")
    void limitsGuestPerVisitorId() {
      UUID visitor = UUID.randomUUID();
      assertThat(guestPost(visitor, "첫 훈수", "지나가던")).hasStatusOk();

      MvcTestResult blocked = guestPost(visitor, "또 훈수", "다른이름");

      assertThat(blocked).hasStatus(429);
      assertThat(typeOf(blocked)).isEqualTo("rate-limited");
      assertThat(blocked.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotNull();
      assertThat(guestPost(UUID.randomUUID(), "다른 손님", "지나가던")).hasStatusOk();
      assertThat(commentCount()).isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("목록")
  class ListComments {

    @Test
    @DisplayName("누구나 최신순으로 읽고, 커서·개수로 이어 읽으며 마지막 쪽의 다음 커서는 null 이다")
    void pagesNewestFirst() {
      List<Long> ids = postGuestComments(5);

      MvcTestResult first = mvc.get().uri(PATH).param("limit", "2").exchange();
      assertThat(first).hasStatusOk();
      assertThat(itemIds(first)).containsExactly(ids.get(4), ids.get(3));
      assertThat(nextCursor(first)).isEqualTo(String.valueOf(ids.get(3)));

      MvcTestResult second =
          mvc.get().uri(PATH).param("cursor", nextCursor(first)).param("limit", "2").exchange();
      assertThat(itemIds(second)).containsExactly(ids.get(2), ids.get(1));
      assertThat(nextCursor(second)).isEqualTo(String.valueOf(ids.get(1)));

      MvcTestResult last =
          mvc.get().uri(PATH).param("cursor", nextCursor(second)).param("limit", "2").exchange();
      assertThat(itemIds(last)).containsExactly(ids.get(0));
      assertThat(nextCursor(last)).isNull();
    }

    @Test
    @DisplayName("개수를 안 주면 20개씩이고, 남은 수가 개수와 같으면 다음 커서는 null 이다")
    void defaultsToTwenty() {
      postGuestComments(21);

      MvcTestResult first = mvc.get().uri(PATH).exchange();
      assertThat(itemIds(first)).hasSize(20);

      MvcTestResult rest = mvc.get().uri(PATH).param("cursor", nextCursor(first)).exchange();
      assertThat(itemIds(rest)).hasSize(1);
      assertThat(nextCursor(rest)).isNull();

      MvcTestResult exact = mvc.get().uri(PATH).param("limit", "21").exchange();
      assertThat(itemIds(exact)).hasSize(21);
      assertThat(nextCursor(exact)).isNull();
    }

    @Test
    @DisplayName("회원이 보면 자기 댓글만 mine 이 true 다")
    void marksOwnComments() {
      String token = memberToken();
      long mine = idOf(memberPost(token, "내 훈수", null));
      long other = idOf(guestPost(UUID.randomUUID(), "남의 훈수", "지나가던"));

      MvcTestResult asMember = mvc.get().uri(PATH).headers(bearer(token)).exchange();
      assertThat(
              JsonPath.<List<Boolean>>read(
                  bodyOf(asMember), "$.items[?(@.id == %d)].mine".formatted(mine)))
          .containsExactly(true);
      assertThat(
              JsonPath.<List<Boolean>>read(
                  bodyOf(asMember), "$.items[?(@.id == %d)].mine".formatted(other)))
          .containsExactly(false);

      MvcTestResult anonymous = mvc.get().uri(PATH).exchange();
      assertThat(JsonPath.<List<Boolean>>read(bodyOf(anonymous), "$.items[*].mine"))
          .containsOnly(false);
    }

    @Test
    @DisplayName("틀린 커서는 400 invalid-request 다")
    void rejectsMalformedCursor() {
      assertBadRequest(mvc.get().uri(PATH).param("cursor", "abc").exchange());
      assertBadRequest(mvc.get().uri(PATH).param("limit", "51").exchange());
    }

    @Test
    @DisplayName("탈퇴 회원의 댓글은 빠지고, 빠진 만큼 다음 댓글로 쪽을 채운다")
    void excludesWithdrawnMembers() {
      long guest = idOf(guestPost(UUID.randomUUID(), "남는 훈수", "지나가던"));
      long withdrawn = idOf(memberPost(memberToken(), "곧 탈퇴", null));
      jdbcTemplate.update(
          "update users set deleted_at = now() where id = (select user_id from event_kurumi_comment where id = ?)",
          withdrawn);

      MvcTestResult result = mvc.get().uri(PATH).param("limit", "1").exchange();

      assertThat(itemIds(result)).containsExactly(guest);
      assertThat(nextCursor(result)).isNull();
    }
  }

  @Nested
  @DisplayName("지우기")
  class Delete {

    @Test
    @DisplayName("회원은 자기 댓글을 지우고 번호를 받는다 — 신고 행도 함께 사라진다")
    void deletesOwnComment() {
      String token = memberToken();
      long id = idOf(memberPost(token, "지울 훈수", null));
      assertThat(guestReport(id, UUID.randomUUID())).hasStatusOk();

      MvcTestResult result = mvc.delete().uri(PATH + "/{id}", id).headers(bearer(token)).exchange();

      assertThat(result).hasStatusOk();
      assertThat(((Number) read(result, "$.id")).longValue()).isEqualTo(id);
      assertThat(commentCount()).isZero();
      assertThat(
              jdbcTemplate.queryForObject(
                  "select count(*) from event_kurumi_comment_report", Long.class))
          .isZero();
    }

    @Test
    @DisplayName("남의 댓글·비회원 댓글은 403 event-comment-forbidden, 없는 댓글은 404, 토큰 없으면 401 이다")
    void rejectsOthers() {
      String owner = memberToken();
      long memberComment = idOf(memberPost(owner, "주인 훈수", null));
      long guestComment = idOf(guestPost(UUID.randomUUID(), "손님 훈수", "지나가던"));
      String stranger = memberToken("google-sub-kurumi-stranger");

      MvcTestResult others =
          mvc.delete().uri(PATH + "/{id}", memberComment).headers(bearer(stranger)).exchange();
      assertThat(others).hasStatus(403);
      assertThat(typeOf(others)).isEqualTo("event-comment-forbidden");

      MvcTestResult guests =
          mvc.delete().uri(PATH + "/{id}", guestComment).headers(bearer(stranger)).exchange();
      assertThat(guests).hasStatus(403);
      assertThat(typeOf(guests)).isEqualTo("event-comment-forbidden");

      MvcTestResult missing =
          mvc.delete()
              .uri(PATH + "/{id}", guestComment + 1000)
              .headers(bearer(stranger))
              .exchange();
      assertThat(missing).hasStatus(404);
      assertThat(typeOf(missing)).isEqualTo("event-comment-not-found");

      MvcTestResult anonymous = mvc.delete().uri(PATH + "/{id}", memberComment).exchange();
      assertThat(anonymous).hasStatus(401);
      assertThat(typeOf(anonymous)).isEqualTo("unauthenticated");

      assertThat(commentCount()).isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("신고")
  class Report {

    @Test
    @DisplayName("서로 다른 신고자 3명(회원·방문자 섞어)이면 가려지고 목록에서 빠진다 — 같은 사람의 재신고는 세지 않는다")
    void hidesAfterThreeDistinctReporters() {
      long target = idOf(guestPost(UUID.randomUUID(), "신고될 훈수", "지나가던"));
      long other = idOf(guestPost(UUID.randomUUID(), "남는 훈수", "지나가던"));
      String member = memberToken();
      UUID firstVisitor = UUID.randomUUID();
      UUID secondVisitor = UUID.randomUUID();

      assertThat(hidden(memberReport(target, member))).isFalse();
      assertThat(hidden(memberReport(target, member))).isFalse();
      assertThat(hidden(guestReport(target, firstVisitor))).isFalse();
      assertThat(hidden(guestReport(target, firstVisitor.toString().toUpperCase()))).isFalse();
      assertThat(reportCountOf(target)).isEqualTo(2);
      assertThat(itemIds(mvc.get().uri(PATH).exchange())).containsExactly(other, target);

      assertThat(hidden(guestReport(target, secondVisitor))).isTrue();

      assertThat(reportCountOf(target)).isEqualTo(3);
      assertThat(itemIds(mvc.get().uri(PATH).exchange())).containsExactly(other);
      assertThat(
              jdbcTemplate.queryForObject(
                  "select count(*) from event_kurumi_comment_report where comment_id = ?",
                  Long.class,
                  target))
          .isEqualTo(3);
    }

    @Test
    @DisplayName("가린 댓글을 다시 신고하면 200 hidden=true, 지우기는 404 다")
    void hiddenCommentStaysHidden() {
      String owner = memberToken();
      long target = idOf(memberPost(owner, "가려질 내 훈수", null));
      jdbcTemplate.update("update event_kurumi_comment set hidden = true where id = ?", target);

      assertThat(hidden(guestReport(target, UUID.randomUUID()))).isTrue();

      MvcTestResult deleted =
          mvc.delete().uri(PATH + "/{id}", target).headers(bearer(owner)).exchange();
      assertThat(deleted).hasStatus(404);
      assertThat(typeOf(deleted)).isEqualTo("event-comment-not-found");
    }

    @Test
    @DisplayName("없는 댓글 신고는 404 event-comment-not-found 다")
    void rejectsMissingComment() {
      MvcTestResult result = guestReport(Long.MAX_VALUE, UUID.randomUUID());

      assertThat(result).hasStatus(404);
      assertThat(typeOf(result)).isEqualTo("event-comment-not-found");
    }
  }

  private String memberToken() {
    return authenticate(registeredSession()).accessToken();
  }

  /** 다른 회원 — 구글 스텁의 계정 번호를 바꿔 새로 가입시킨다. */
  private String memberToken(String googleSub) {
    GoogleOAuthStub.profile(googleSub, "다른회원", googleSub + "@yris.live", null);
    return memberToken();
  }

  private HttpHeaders bearer(String token) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    return headers;
  }

  private MvcTestResult guestPost(UUID visitorId, String content, String guestName) {
    return request(mvc.post().uri(PATH), body(content, guestName))
        .header(VISITOR_HEADER, visitorId.toString())
        .exchange();
  }

  private MvcTestResult guestPostWithResult(
      UUID visitorId, String content, String guestName, String game, String code) {
    return request(mvc.post().uri(PATH), bodyWithResult(content, guestName, game, code))
        .header(VISITOR_HEADER, visitorId.toString())
        .exchange();
  }

  private MvcTestResult memberPost(String token, String content, String guestName) {
    return request(mvc.post().uri(PATH).headers(bearer(token)), body(content, guestName))
        .exchange();
  }

  private MvcTestResult guestReport(long commentId, UUID visitorId) {
    return guestReport(commentId, visitorId.toString());
  }

  private MvcTestResult guestReport(long commentId, String visitorId) {
    return mvc.post()
        .uri(PATH + "/{id}/reports", commentId)
        .header(VISITOR_HEADER, visitorId)
        .exchange();
  }

  private MvcTestResult memberReport(long commentId, String token) {
    return mvc.post().uri(PATH + "/{id}/reports", commentId).headers(bearer(token)).exchange();
  }

  /** 방문자 번호를 바꿔 가며 쓴다 — 30초 한도에 걸리지 않는다. 쓴 순서(번호 오름차순)대로 돌려준다. */
  private List<Long> postGuestComments(int count) {
    return IntStream.range(0, count)
        .mapToObj(index -> idOf(guestPost(UUID.randomUUID(), "훈수 " + index, "손님" + index)))
        .toList();
  }

  private static MockMvcRequestBuilder request(MockMvcRequestBuilder builder, String body) {
    return builder.contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static String body(String content, String guestName) {
    return "{\"content\":%s,\"guestName\":%s}".formatted(quoted(content), quoted(guestName));
  }

  private static String bodyWithResult(String content, String guestName, String game, String code) {
    return "{\"content\":%s,\"guestName\":%s,\"result\":{\"game\":%s,\"code\":%s}}"
        .formatted(quoted(content), quoted(guestName), quoted(game), quoted(code));
  }

  private static String quoted(String value) {
    return value == null ? "null" : "\"" + value + "\"";
  }

  private <T> T read(MvcTestResult result, String path) {
    return JsonPath.read(bodyOf(result), path);
  }

  private String text(MvcTestResult result, String path) {
    return read(result, path);
  }

  private long idOf(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return ((Number) read(result, "$.id")).longValue();
  }

  private List<Long> itemIds(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    List<Number> ids = read(result, "$.items[*].id");
    return ids.stream().map(Number::longValue).toList();
  }

  private String nextCursor(MvcTestResult result) {
    return read(result, "$.nextCursor");
  }

  private boolean hidden(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return read(result, "$.hidden");
  }

  private String typeOf(MvcTestResult result) {
    return read(result, "$.type");
  }

  private void assertBadRequest(MvcTestResult result) {
    assertThat(result).hasStatus(400);
    assertThat(typeOf(result)).isEqualTo("invalid-request");
  }

  private long commentCount() {
    return jdbcTemplate.queryForObject("select count(*) from event_kurumi_comment", Long.class);
  }

  private int reportCountOf(long commentId) {
    return jdbcTemplate.queryForObject(
        "select report_count from event_kurumi_comment where id = ?", Integer.class, commentId);
  }

  private String nicknameOf(long commentId) {
    return jdbcTemplate.queryForObject(
        """
        select p.nickname from user_profiles p
          join event_kurumi_comment c on c.user_id = p.user_id
         where c.id = ?
        """,
        String.class,
        commentId);
  }

  private long nicknameCodeOf(long commentId) {
    return jdbcTemplate.queryForObject(
        """
        select p.nickname_code from user_profiles p
          join event_kurumi_comment c on c.user_id = p.user_id
         where c.id = ?
        """,
        Long.class,
        commentId);
  }
}
