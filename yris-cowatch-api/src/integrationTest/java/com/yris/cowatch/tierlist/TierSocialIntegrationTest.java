package com.yris.cowatch.tierlist;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.testsupport.TestTokens;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** 티어표 좋아요·댓글·답글·삭제·신고 REST. */
class TierSocialIntegrationTest extends TierIntegrationTestSupport {

  static final String GUEST = "{\"body\":\"%s\",\"guestName\":\"손님\",\"password\":\"1234\"}";

  JsonNode writeGuest(String boardId, String body, UUID visitor) throws Exception {
    return ok(
        call(
            "POST",
            "/v1/tier-boards/" + boardId + "/comments",
            GUEST.formatted(body),
            visitor,
            null));
  }

  JsonNode reply(String boardId, long parentId, String body) throws Exception {
    return ok(
        call(
            "POST",
            "/v1/tier-boards/" + boardId + "/comments",
            "{\"parentId\":%d,\"body\":\"%s\",\"guestName\":\"손님\",\"password\":\"1234\"}"
                .formatted(parentId, body),
            null,
            null));
  }

  JsonNode page(String boardId, String query) throws Exception {
    return ok(call("GET", "/v1/tier-boards/" + boardId + "/comments" + query, null, null, null));
  }

  int boardCount(String boardId, String column) {
    return jdbc.queryForObject(
        "SELECT " + column + " FROM tier_board WHERE board_uid = ?", Integer.class, boardId);
  }

  HttpResponse<String> delete(long commentId, String json, UUID member) throws Exception {
    return call("POST", "/v1/tier-comments/" + commentId + "/deletion", json, null, member);
  }

  HttpResponse<String> report(long commentId, String json, UUID visitor, UUID member)
      throws Exception {
    return call("POST", "/v1/tier-comments/" + commentId + "/reports", json, visitor, member);
  }

  @Nested
  @DisplayName("좋아요")
  class Likes {

    @Test
    @DisplayName("같은 방문자 번호로 두 번 켜도 1이고, 두 번 꺼도 0이며 둘째도 200이다")
    void togglesIdempotently() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "좋아요");
      UUID visitor = UUID.randomUUID();
      String path = "/v1/tier-boards/" + boardId + "/like";

      JsonNode first = ok(call("PUT", path, null, visitor, null));
      JsonNode second = ok(call("PUT", path, null, visitor, null));
      JsonNode snapshot = ok(call("GET", "/v1/tier-boards/" + boardId, null, visitor, null));
      ok(call("DELETE", path, null, visitor, null));
      JsonNode off = ok(call("DELETE", path, null, visitor, null));

      assertThat(first.get("liked").asBoolean()).isTrue();
      assertThat(second.get("likeCount").asInt()).isEqualTo(1);
      assertThat(snapshot.get("liked").asBoolean()).isTrue();
      assertThat(off.get("liked").asBoolean()).isFalse();
      assertThat(off.get("likeCount").asInt()).isZero();
      assertThat(boardCount(boardId, "like_count")).isZero();
    }

    @Test
    @DisplayName("방문자 번호 없이 누르면 400 visitor-id-required, 없는 티어표는 404다")
    void validates() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "좋아요");

      problem(
          call("PUT", "/v1/tier-boards/" + boardId + "/like", null, null, null),
          400,
          "visitor-id-required");
      problem(
          call(
              "PUT",
              "/v1/tier-boards/t_" + "0".repeat(32) + "/like",
              null,
              UUID.randomUUID(),
              null),
          404,
          "tier-board-not-found");
    }
  }

  @Nested
  @DisplayName("댓글 쓰기")
  class Write {

    @Test
    @DisplayName("비회원은 이름·비밀번호로 쓰고 member: false, 회원은 닉네임과 mine: true다")
    void writesGuestAndMember() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "댓글");

      JsonNode guest = writeGuest(boardId, " 첫 댓글 ", UUID.randomUUID());
      JsonNode member =
          ok(
              call(
                  "POST",
                  "/v1/tier-boards/" + boardId + "/comments",
                  "{\"body\":\"회원 댓글\",\"guestName\":\"무시\",\"password\":\"x\"}",
                  null,
                  StubFixtures.U1));

      assertThat(guest.get("author").get("member").asBoolean()).isFalse();
      assertThat(guest.get("author").get("name").asString()).isEqualTo("손님");
      assertThat(guest.get("body").asString()).isEqualTo("첫 댓글");
      assertThat(guest.get("mine").asBoolean()).isFalse();
      assertThat(guest.get("replies")).isEmpty();
      assertThat(member.get("author").get("name").asString()).isEqualTo("민우");
      assertThat(member.get("author").get("member").asBoolean()).isTrue();
      assertThat(member.get("mine").asBoolean()).isTrue();
      assertThat(boardCount(boardId, "comment_count")).isEqualTo(2);
      assertThat(
              jdbc.queryForObject(
                  "SELECT password_hash FROM tier_comment WHERE id = ?",
                  String.class,
                  guest.get("id").asLong()))
          .startsWith("$2a$10$");
    }

    @Test
    @DisplayName("Authorization이 왔는데 무효면 401 unauthenticated다")
    void rejectsBrokenToken() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "댓글");
      problem(
          send(
              "POST",
              "/v1/tier-boards/" + boardId + "/comments",
              GUEST.formatted("본문"),
              null,
              "Bearer broken"),
          401,
          "unauthenticated");
    }

    @Test
    @DisplayName("같이보기 비회원 토큰은 티어표의 회원이 아니라 403 member-required이고 댓글이 생기지 않는다")
    void rejectsGuestToken() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "댓글");
      problem(
          send(
              "POST",
              "/v1/tier-boards/" + boardId + "/comments",
              GUEST.formatted("본문"),
              null,
              "Bearer " + TestTokens.guestAccess(UUID.randomUUID(), "손님", "000001")),
          403,
          "member-required");

      assertThat(boardCount(boardId, "comment_count")).isZero();
    }

    @Test
    @DisplayName("답글은 부모 reply_count를 올리고 첫 쪽 replies에 보이며, 답글의 답글은 400 invalid-parent다")
    void replies() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "답글");
      long parent = writeGuest(boardId, "부모", null).get("id").asLong();

      long child = reply(boardId, parent, "자식").get("id").asLong();
      HttpResponse<String> grandChild =
          call(
              "POST",
              "/v1/tier-boards/" + boardId + "/comments",
              "{\"parentId\":%d,\"body\":\"손주\",\"guestName\":\"손님\",\"password\":\"1234\"}"
                  .formatted(child),
              null,
              null);

      problem(grandChild, 400, "invalid-parent");
      JsonNode top = page(boardId, "").get("comments").get(0);
      assertThat(top.get("replyCount").asInt()).isEqualTo(1);
      assertThat(top.get("replies").get(0).get("id").asLong()).isEqualTo(child);
      assertThat(top.get("replies").get(0).get("parentId").asLong()).isEqualTo(parent);
      assertThat(boardCount(boardId, "comment_count")).isEqualTo(2);
      JsonNode replies =
          ok(call("GET", "/v1/tier-comments/" + parent + "/replies", null, null, null));
      assertThat(replies.get("replies")).hasSize(1);
      assertThat(replies.get("hasMore").asBoolean()).isFalse();
      problem(
          call("GET", "/v1/tier-comments/" + child + "/replies", null, null, null),
          404,
          "tier-comment-not-found");
    }

    @Test
    @DisplayName("본문 501자·비밀번호 3자·이름 없음은 400 invalid-request다")
    void validates() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "형식");
      String path = "/v1/tier-boards/" + boardId + "/comments";

      problem(
          call("POST", path, GUEST.formatted("가".repeat(501)), null, null), 400, "invalid-request");
      problem(
          call(
              "POST",
              path,
              "{\"body\":\"본문\",\"guestName\":\"손님\",\"password\":\"123\"}",
              null,
              null),
          400,
          "invalid-request");
      problem(
          call("POST", path, "{\"body\":\"본문\",\"password\":\"1234\"}", null, null),
          400,
          "invalid-request");
      assertThat(boardCount(boardId, "comment_count")).isZero();
    }
  }

  @Nested
  @DisplayName("댓글 읽기")
  class Read {

    @Test
    @DisplayName("size=2면 첫 쪽 2개와 nextBefore, 둘째 쪽 1개와 null이고 ?after=는 그 뒤 새 댓글만 준다")
    void pages() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "쪽");
      long first = writeGuest(boardId, "하나", null).get("id").asLong();
      long second = writeGuest(boardId, "둘", null).get("id").asLong();
      long third = writeGuest(boardId, "셋", null).get("id").asLong();

      JsonNode top = page(boardId, "?size=2");
      JsonNode rest = page(boardId, "?size=2&before=" + top.get("nextBefore").asLong());
      long fourth = writeGuest(boardId, "넷", null).get("id").asLong();
      JsonNode fresh = page(boardId, "?after=" + third);

      assertThat(top.get("comments").valueStream().map(c -> c.get("id").asLong()))
          .containsExactly(third, second);
      assertThat(rest.get("comments").valueStream().map(c -> c.get("id").asLong()))
          .containsExactly(first);
      assertThat(rest.get("nextBefore").isNull()).isTrue();
      assertThat(fresh.get("comments").valueStream().map(c -> c.get("id").asLong()))
          .containsExactly(fourth);
      assertThat(fresh.get("hasMore").asBoolean()).isFalse();
      problem(
          call(
              "GET", "/v1/tier-boards/" + boardId + "/comments?before=5&after=1", null, null, null),
          400,
          "invalid-request");
    }

    @Test
    @DisplayName("답글 있는 최상위 삭제는 deleted로 남고, 답글 없는 최상위 삭제는 목록에서 빠진다")
    void deletedTopLevel() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "삭제");
      long withReply = writeGuest(boardId, "답글 있음", null).get("id").asLong();
      reply(boardId, withReply, "답글");
      long alone = writeGuest(boardId, "혼자", null).get("id").asLong();

      ok(delete(withReply, "{\"password\":\"1234\"}", null));
      ok(delete(alone, "{\"password\":\"1234\"}", null));

      JsonNode comments = page(boardId, "").get("comments");
      assertThat(comments).hasSize(1);
      JsonNode kept = comments.get(0);
      assertThat(kept.get("id").asLong()).isEqualTo(withReply);
      assertThat(kept.get("deleted").asBoolean()).isTrue();
      assertThat(kept.get("author").isNull()).isTrue();
      assertThat(kept.get("body").isNull()).isTrue();
      assertThat(kept.get("replies")).hasSize(1);
      assertThat(boardCount(boardId, "comment_count")).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("삭제")
  class Delete {

    @Test
    @DisplayName("비회원 댓글은 맞는 비밀번호면 지우고 틀리면 403 wrong-password, 다시 지우면 200 {}다")
    void guestDelete() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "삭제");
      long comment = writeGuest(boardId, "지울 댓글", null).get("id").asLong();

      problem(delete(comment, "{\"password\":\"9999\"}", null), 403, "wrong-password");
      JsonNode deleted = ok(delete(comment, "{\"password\":\"1234\"}", null));
      JsonNode again = ok(delete(comment, null, null));

      assertThat(deleted.isEmpty()).isTrue();
      assertThat(again.isEmpty()).isTrue();
      assertThat(boardCount(boardId, "comment_count")).isZero();
    }

    @Test
    @DisplayName("회원 댓글은 다른 회원·토큰 없음이면 403 not-comment-author, 작성자는 지운다")
    void memberDelete() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "삭제");
      long comment =
          ok(call(
                  "POST",
                  "/v1/tier-boards/" + boardId + "/comments",
                  "{\"body\":\"회원 댓글\"}",
                  null,
                  StubFixtures.U1))
              .get("id")
              .asLong();

      problem(delete(comment, null, StubFixtures.U2), 403, "not-comment-author");
      problem(delete(comment, null, null), 403, "not-comment-author");
      ok(delete(comment, null, StubFixtures.U1));

      assertThat(boardCount(boardId, "comment_count")).isZero();
    }
  }

  @Nested
  @DisplayName("신고")
  class Reports {

    @Test
    @DisplayName(
        "같은 방문자 번호의 두 번 신고는 둘 다 200 {}이고 행은 하나, 작성 회원의 토큰으로 낸 신고는 행이 없고 같은 브라우저라도 토큰 없이 내면 접수한다")
    void acceptsOnceAndIgnoresOwn() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "신고");
      UUID writer = UUID.randomUUID();
      long comment =
          ok(call(
                  "POST",
                  "/v1/tier-boards/" + boardId + "/comments",
                  "{\"body\":\"신고 대상\"}",
                  writer,
                  StubFixtures.U1))
              .get("id")
              .asLong();
      UUID reporter = UUID.randomUUID();

      JsonNode first = ok(report(comment, "{\"reason\":\"ABUSE\"}", reporter, null));
      ok(report(comment, "{\"reason\":\"SPOILER\"}", reporter, null));
      ok(report(comment, "{\"reason\":\"ABUSE\"}", writer, StubFixtures.U1));
      ok(report(comment, "{\"reason\":\"ABUSE\"}", writer, null));

      assertThat(first.isEmpty()).isTrue();
      assertThat(jdbc.queryForList("SELECT reporter_key FROM tier_comment_report", String.class))
          .containsExactlyInAnyOrder("visitor:" + reporter, "visitor:" + writer);
    }

    @Test
    @DisplayName("사유 코드 소문자·기타 사유 없음은 400, 신고자가 없으면 400 visitor-id-required, 없는 댓글은 404다")
    void validates() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "신고");
      long comment = writeGuest(boardId, "신고 대상", null).get("id").asLong();
      UUID reporter = UUID.randomUUID();

      problem(report(comment, "{\"reason\":\"abuse\"}", reporter, null), 400, "invalid-request");
      problem(report(comment, "{\"reason\":\"OTHER\"}", reporter, null), 400, "invalid-request");
      problem(report(comment, "{\"reason\":\"ABUSE\"}", null, null), 400, "visitor-id-required");
      problem(
          report(999_999, "{\"reason\":\"ABUSE\"}", reporter, null), 404, "tier-comment-not-found");
      ok(report(comment, "{\"reason\":\"OTHER\",\"reasonText\":\" 기타 \"}", null, StubFixtures.U1));
      assertThat(
              jdbc.queryForObject(
                  "SELECT reporter_key || '/' || reason_text FROM tier_comment_report",
                  String.class))
          .isEqualTo("member:" + StubFixtures.U1 + "/기타");
    }
  }
}
