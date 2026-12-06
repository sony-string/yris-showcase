package com.yris.core.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.common.web.VisitorCookies;
import com.yris.core.support.AuthIntegrationTestSupport;
import com.yris.core.support.GoogleOAuthStub;
import jakarta.servlet.http.Cookie;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester.MockMvcRequestBuilder;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이벤트 댓글 — 실제 필터(인증·방문자 번호)·DB·Redis 를 거친 쓰기·목록·지우기·신고와 이벤트 가르기.
 *
 * <p>댓글을 받는 이벤트는 지금 {@code hero-rank} 하나라 HTTP 로는 다른 이벤트에 쓸 수 없다. 다른 이벤트의 댓글은 표에 직접 넣어 「이 이벤트에서는 안
 * 보이고 못 건드린다」를 본다.
 *
 * <p>30초 한도는 운영 값 그대로 본다. 케이스마다 한도 키를 지우고, 여러 댓글이 필요한 케이스는 사람(방문자 번호·계정)을 바꿔 쓴다.
 */
class EventCommentIntegrationTest extends AuthIntegrationTestSupport {

  private static final String EVENT = "hero-rank";
  private static final String OTHER_EVENT = "other-event";
  private static final String PATH = "/v1/events/hero-rank/comments";
  private static final String UNKNOWN_PATH = "/v1/events/no-such-event/comments";
  private static final String KURUMI_PATH = "/v1/events/kurumi/comments";
  private static final String VISITOR_HEADER = "X-Yris-Visitor-Id";

  @Autowired private StringRedisTemplate redisTemplate;

  @BeforeEach
  void prepareCommentData() {
    jdbcTemplate.update("delete from event_comment");
    jdbcTemplate.update("delete from event_kurumi_comment");
    Set<String> keys = new HashSet<>(redisTemplate.keys("event:comment:*"));
    keys.addAll(redisTemplate.keys("event:kurumi:*"));
    if (!keys.isEmpty()) {
      redisTemplate.delete(keys);
    }
  }

  @Nested
  @DisplayName("쓰기")
  class Post {

    @Test
    @DisplayName("비회원은 방문자 번호 헤더와 입력한 이름으로 쓰고, 코드는 null·mine 은 false 다. 그 이벤트 키로 남는다")
    void postsAsGuest() {
      MvcTestResult result = guestPost(UUID.randomUUID(), "  S급 가즈아 ", " 지나가던 ");

      assertThat(result).hasStatusOk();
      assertThat(text(result, "$.authorType")).isEqualTo("GUEST");
      assertThat(text(result, "$.authorName")).isEqualTo("지나가던");
      assertThat((Object) read(result, "$.authorCode")).isNull();
      assertThat(text(result, "$.content")).isEqualTo("S급 가즈아");
      assertThat((Boolean) read(result, "$.mine")).isFalse();
      assertThat((Object) read(result, "$.result")).isNull();
      assertThat((String) read(result, "$.createdAt")).matches("\\d{4}-\\d{2}-\\d{2}T[\\d:]{8}Z");
      assertThat(
              jdbcTemplate.queryForList(
                  "select event_key || ':' || guest_name from event_comment where user_id is null",
                  String.class))
          .containsExactly("hero-rank:지나가던");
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

      MvcTestResult result = memberPost(token, "원펀맨 정주행 끝", "무시될이름");

      assertThat(result).hasStatusOk();
      long id = ((Number) read(result, "$.id")).longValue();
      assertThat(text(result, "$.authorType")).isEqualTo("MEMBER");
      assertThat(text(result, "$.authorName")).isEqualTo(nicknameOf(id));
      assertThat(text(result, "$.authorCode")).isEqualTo("%06d".formatted(nicknameCodeOf(id)));
      assertThat((Boolean) read(result, "$.mine")).isTrue();
      assertThat(
              jdbcTemplate.queryForObject(
                  "select guest_name from event_comment where id = ?", String.class, id))
          .isNull();
    }

    @Test
    @DisplayName("본문이 300자를 넘거나 비회원 이름이 없거나 짧으면 400 invalid-request 이고, 한도를 쓰지 않는다")
    void rejectsInvalidBodiesWithoutSpendingCooldown() {
      UUID visitor = UUID.randomUUID();
      String token = memberToken();

      assertBadRequest(guestPost(visitor, "가".repeat(301), "지나가던"));
      assertBadRequest(guestPost(visitor, "C급", null));
      assertBadRequest(guestPost(visitor, "C급", " 가 "));
      assertBadRequest(memberPost(token, "   ", null));

      assertThat(guestPost(visitor, "가".repeat(300), "지나가던")).hasStatusOk();
      assertThat(memberPost(token, "이제 된다", null)).hasStatusOk();
    }

    @Test
    @DisplayName("게임 결과를 실으면 두 칸에 남고 응답·목록에 그대로 실린다. 결과 없이 쓴 댓글의 result 는 null 이다")
    void storesGameResult() {
      String token = memberToken();
      MvcTestResult guest = guestPostWithResult(UUID.randomUUID(), "B급 나왔다", "지나가던", "exam", "823");
      MvcTestResult member =
          request(
                  mvc.post().uri(PATH).headers(bearer(token)),
                  bodyWithResult("만점이다", null, "exam", "1000"))
              .exchange();
      long plainId = idOf(guestPost(UUID.randomUUID(), "그냥 응원", "구경꾼"));

      assertThat(guest).hasStatusOk();
      assertThat(text(guest, "$.result.game")).isEqualTo("exam");
      assertThat(text(guest, "$.result.code")).isEqualTo("823");
      assertThat(member).hasStatusOk();
      assertThat(text(member, "$.result.code")).isEqualTo("1000");
      assertThat(
              jdbcTemplate.queryForList(
                  "select result_game || ':' || result_code from event_comment"
                      + " where result_game is not null order by id",
                  String.class))
          .containsExactly("exam:823", "exam:1000");

      MvcTestResult list = mvc.get().uri(PATH).exchange();
      assertThat(itemIds(list)).containsExactly(plainId, idOf(member), idOf(guest));
      assertThat((Object) read(list, "$.items[0].result")).isNull();
      assertThat(text(list, "$.items[1].result.code")).isEqualTo("1000");
      assertThat(text(list, "$.items[2].result.game")).isEqualTo("exam");
    }

    @Test
    @DisplayName("형식이 아닌 게임 이름이나 결과 코드는 400 invalid-request 이고, 한도를 쓰지 않는다")
    void rejectsInvalidGameResultWithoutSpendingCooldown() {
      UUID visitor = UUID.randomUUID();

      assertBadRequest(guestPostWithResult(visitor, "C급", "지나가던", "EXAM", "823"));
      assertBadRequest(guestPostWithResult(visitor, "C급", "지나가던", "a".repeat(17), "823"));
      assertBadRequest(guestPostWithResult(visitor, "C급", "지나가던", "exam", "팔백"));
      assertBadRequest(guestPostWithResult(visitor, "C급", "지나가던", "exam", "a".repeat(65)));

      assertThat(guestPostWithResult(visitor, "C급", "지나가던", "exam", "82.3-x")).hasStatusOk();
      assertThat(commentCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Bearer 를 실었는데 토큰이 무효면 비회원으로 쓰지 않고 401 unauthenticated 다")
    void rejectsInvalidBearer() {
      MvcTestResult result =
          request(mvc.post().uri(PATH).headers(bearer("not-a-token")), body("C급", "지나가던"))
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
      String second = memberToken("google-sub-hero-rank-2");
      assertThat(memberPost(first, "첫 응원", null)).hasStatusOk();

      MvcTestResult blocked = memberPost(first, "또 응원", null);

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
      assertThat(guestPost(visitor, "첫 응원", "지나가던")).hasStatusOk();

      MvcTestResult blocked = guestPost(visitor, "또 응원", "다른이름");

      assertThat(blocked).hasStatus(429);
      assertThat(typeOf(blocked)).isEqualTo("rate-limited");
      assertThat(blocked.getResponse().getHeader(HttpHeaders.RETRY_AFTER)).isNotNull();
      assertThat(guestPost(UUID.randomUUID(), "다른 손님", "지나가던")).hasStatusOk();
      assertThat(commentCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("한도는 이벤트마다 따로다 — 이 이벤트에 쓴 직후에도 쿠루미 이벤트에는 쓴다, 반대도 같다")
    void scopesPerEvent() {
      UUID visitor = UUID.randomUUID();
      String token = memberToken();
      assertThat(guestPost(visitor, "여기 먼저", "지나가던")).hasStatusOk();
      assertThat(memberPost(token, "여기 먼저", null)).hasStatusOk();

      assertThat(
              request(mvc.post().uri(KURUMI_PATH), body("저기도", "지나가던"))
                  .header(VISITOR_HEADER, visitor.toString())
                  .exchange())
          .hasStatusOk();
      assertThat(request(mvc.post().uri(KURUMI_PATH).headers(bearer(token)), body("저기도", null)))
          .hasStatusOk();
      assertThat(redisTemplate.hasKey("event:comment:cooldown:hero-rank:visitor:" + visitor))
          .isTrue();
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
    @DisplayName("빈 커서·빈 개수는 없는 것으로 본다")
    void treatsBlankParametersAsAbsent() {
      long id = idOf(guestPost(UUID.randomUUID(), "하나", "지나가던"));

      MvcTestResult result = mvc.get().uri(PATH).param("cursor", "").param("limit", "").exchange();

      assertThat(itemIds(result)).containsExactly(id);
      assertThat(nextCursor(result)).isNull();
    }

    @Test
    @DisplayName("회원이 보면 자기 댓글만 mine 이 true 다")
    void marksOwnComments() {
      String token = memberToken();
      long mine = idOf(memberPost(token, "내 응원", null));
      long other = idOf(guestPost(UUID.randomUUID(), "남의 응원", "지나가던"));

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
      long guest = idOf(guestPost(UUID.randomUUID(), "남는 응원", "지나가던"));
      long withdrawn = idOf(memberPost(memberToken(), "곧 탈퇴", null));
      jdbcTemplate.update(
          "update users set deleted_at = now() where id = (select user_id from event_comment where id = ?)",
          withdrawn);

      MvcTestResult result = mvc.get().uri(PATH).param("limit", "1").exchange();

      assertThat(itemIds(result)).containsExactly(guest);
      assertThat(nextCursor(result)).isNull();
    }
  }

  @Nested
  @DisplayName("이벤트 가르기")
  class EventScope {

    @Test
    @DisplayName("댓글을 받지 않는 이벤트 키는 목록·쓰기·지우기·신고 모두 404 이고, 아무것도 남지 않는다")
    void unknownEventIsNotFound() {
      UUID visitor = UUID.randomUUID();
      String token = memberToken();
      long existing = insertComment(OTHER_EVENT, "남의 이벤트 댓글");

      assertNotFound(mvc.get().uri(UNKNOWN_PATH).exchange());
      assertNotFound(
          request(mvc.post().uri(UNKNOWN_PATH), body("어디에", "지나가던"))
              .header(VISITOR_HEADER, visitor.toString())
              .exchange());
      assertNotFound(
          request(mvc.post().uri(UNKNOWN_PATH).headers(bearer(token)), body("어디에", null))
              .exchange());
      assertNotFound(
          mvc.delete().uri(UNKNOWN_PATH + "/{id}", existing).headers(bearer(token)).exchange());
      assertNotFound(
          mvc.post()
              .uri(UNKNOWN_PATH + "/{id}/reports", existing)
              .header(VISITOR_HEADER, visitor.toString())
              .exchange());
      // 표에 다른 이벤트의 댓글이 있어도 댓글을 받는 이벤트가 아니면 읽히지 않는다.
      assertNotFound(mvc.get().uri("/v1/events/{key}/comments", OTHER_EVENT).exchange());

      assertThat(commentCount()).isEqualTo(1);
      assertThat(reportCountOf(existing)).isZero();
      // 404 로 끊긴 쓰기는 한도를 잡지 않는다.
      assertThat(redisTemplate.keys("event:comment:cooldown:*")).isEmpty();
      assertThat(guestPost(visitor, "여기엔 쓴다", "지나가던")).hasStatusOk();
      assertThat(memberPost(token, "여기엔 쓴다", null)).hasStatusOk();
    }

    @Test
    @DisplayName("다른 이벤트의 댓글은 이 이벤트의 목록에 나오지 않고, 쿠루미 이벤트 댓글과도 섞이지 않는다")
    void listsOnlyThisEvent() {
      long other = insertComment(OTHER_EVENT, "남의 이벤트 댓글");
      long mine = idOf(guestPost(UUID.randomUUID(), "이 이벤트 댓글", "지나가던"));
      long later = insertComment(OTHER_EVENT, "나중에 쓴 남의 이벤트 댓글");
      MvcTestResult kurumi =
          request(mvc.post().uri(KURUMI_PATH), body("쿠루미 쪽", "지나가던"))
              .header(VISITOR_HEADER, UUID.randomUUID().toString())
              .exchange();
      assertThat(kurumi).hasStatusOk();

      MvcTestResult result = mvc.get().uri(PATH).param("limit", "1").exchange();

      assertThat(itemIds(result)).containsExactly(mine);
      assertThat(nextCursor(result)).isNull();
      assertThat(itemIds(mvc.get().uri(KURUMI_PATH).exchange())).containsExactly(idOf(kurumi));
      assertThat(other).isLessThan(mine);
      assertThat(later).isGreaterThan(mine);
    }

    @Test
    @DisplayName("다른 이벤트의 댓글 번호로 지우거나 신고하면 404 event-comment-not-found 이고 그 댓글은 그대로다")
    void otherEventCommentIsNotFound() {
      String token = memberToken();
      long ownOther = idOf(memberPost(token, "내가 쓰고 다른 이벤트로 옮길 댓글", null));
      jdbcTemplate.update(
          "update event_comment set event_key = ? where id = ?", OTHER_EVENT, ownOther);

      MvcTestResult deleted =
          mvc.delete().uri(PATH + "/{id}", ownOther).headers(bearer(token)).exchange();
      assertThat(deleted).hasStatus(404);
      assertThat(typeOf(deleted)).isEqualTo("event-comment-not-found");

      MvcTestResult reported = guestReport(ownOther, UUID.randomUUID());
      assertThat(reported).hasStatus(404);
      assertThat(typeOf(reported)).isEqualTo("event-comment-not-found");

      MvcTestResult memberReported = memberReport(ownOther, token);
      assertThat(memberReported).hasStatus(404);
      assertThat(typeOf(memberReported)).isEqualTo("event-comment-not-found");

      assertThat(commentCount()).isEqualTo(1);
      assertThat(reportCountOf(ownOther)).isZero();
      assertThat(
              jdbcTemplate.queryForObject("select count(*) from event_comment_report", Long.class))
          .isZero();
    }

    @Test
    @DisplayName("표는 이벤트 키 형식(영문 소문자로 시작하는 소문자·숫자·하이픈 1~32자)만 받는다")
    void rejectsMalformedEventKeyInTable() {
      assertThatThrownBy(() -> insertComment("Hero Rank", "형식 밖"))
          .isInstanceOf(DataIntegrityViolationException.class);
      assertThatThrownBy(() -> insertComment("a".repeat(33), "너무 긴 키"))
          .isInstanceOf(DataIntegrityViolationException.class);
      assertThat(commentCount()).isZero();
    }
  }

  @Nested
  @DisplayName("지우기")
  class Delete {

    @Test
    @DisplayName("회원은 자기 댓글을 지우고 번호를 받는다 — 신고 행도 함께 사라진다")
    void deletesOwnComment() {
      String token = memberToken();
      long id = idOf(memberPost(token, "지울 응원", null));
      assertThat(guestReport(id, UUID.randomUUID())).hasStatusOk();

      MvcTestResult result = mvc.delete().uri(PATH + "/{id}", id).headers(bearer(token)).exchange();

      assertThat(result).hasStatusOk();
      assertThat(((Number) read(result, "$.id")).longValue()).isEqualTo(id);
      assertThat(commentCount()).isZero();
      assertThat(
              jdbcTemplate.queryForObject("select count(*) from event_comment_report", Long.class))
          .isZero();
    }

    @Test
    @DisplayName("남의 댓글·비회원 댓글은 403 event-comment-forbidden, 없는 댓글은 404, 토큰 없으면 401 이다")
    void rejectsOthers() {
      String owner = memberToken();
      long memberComment = idOf(memberPost(owner, "주인 응원", null));
      long guestComment = idOf(guestPost(UUID.randomUUID(), "손님 응원", "지나가던"));
      String stranger = memberToken("google-sub-hero-rank-stranger");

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
      long target = idOf(guestPost(UUID.randomUUID(), "신고될 응원", "지나가던"));
      long other = idOf(guestPost(UUID.randomUUID(), "남는 응원", "지나가던"));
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
                  "select count(*) from event_comment_report where comment_id = ?",
                  Long.class,
                  target))
          .isEqualTo(3);
    }

    @Test
    @DisplayName("가린 댓글을 다시 신고하면 200 hidden=true, 지우기는 404 다")
    void hiddenCommentStaysHidden() {
      String owner = memberToken();
      long target = idOf(memberPost(owner, "가려질 내 응원", null));
      jdbcTemplate.update("update event_comment set hidden = true where id = ?", target);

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

  /** 다른 이벤트의 비회원 댓글을 표에 바로 넣는다 — 댓글을 받는 이벤트가 하나뿐이라 HTTP 로는 못 넣는다. */
  private long insertComment(String eventKey, String content) {
    return jdbcTemplate.queryForObject(
        "insert into event_comment (event_key, guest_name, content) values (?, '다른손님', ?)"
            + " returning id",
        Long.class,
        eventKey,
        content);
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
        .mapToObj(index -> idOf(guestPost(UUID.randomUUID(), "응원 " + index, "손님" + index)))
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

  private void assertNotFound(MvcTestResult result) {
    assertThat(result).hasStatus(404);
    assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(((Number) read(result, "$.status")).intValue()).isEqualTo(404);
  }

  private long commentCount() {
    return jdbcTemplate.queryForObject("select count(*) from event_comment", Long.class);
  }

  private int reportCountOf(long commentId) {
    return jdbcTemplate.queryForObject(
        "select report_count from event_comment where id = ?", Integer.class, commentId);
  }

  private String nicknameOf(long commentId) {
    return jdbcTemplate.queryForObject(
        """
        select p.nickname from user_profiles p
          join event_comment c on c.user_id = p.user_id
         where c.id = ?
        """,
        String.class,
        commentId);
  }

  private long nicknameCodeOf(long commentId) {
    return jdbcTemplate.queryForObject(
        """
        select p.nickname_code from user_profiles p
          join event_comment c on c.user_id = p.user_id
         where c.id = ?
        """,
        Long.class,
        commentId);
  }
}
