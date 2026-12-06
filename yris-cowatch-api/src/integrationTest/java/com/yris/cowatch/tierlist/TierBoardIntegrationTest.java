package com.yris.cowatch.tierlist;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.testsupport.TestTokens;
import com.yris.cowatch.tierlist.repository.TierRedisKeys;
import com.yris.cowatch.tierlist.repository.TierRedisRepository;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.MoveArgs;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.RateBucket;
import com.yris.cowatch.tierlist.service.TierFlusher;
import com.yris.cowatch.tierlist.service.TierSweeper;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;

/** 티어표 REST(만들기·스냅샷·제목·목록·주인 판정)와 Redis → RDS 반영·유휴 정리. */
class TierBoardIntegrationTest extends TierIntegrationTestSupport {

  static final List<String> SUFFIXES = List.of("Ab1z", "Cd2y", "Ef3x");

  @Autowired TierRedisRepository tierRedis;
  @Autowired TierFlusher flusher;
  @Autowired TierSweeper sweeper;

  /** 이동 스크립트를 직접 돌린다 — 실시간 경로는 실시간 통합 테스트가 본다. */
  void move(String boardId, long itemId, String tier, String key) {
    RateBucket roomy = new RateBucket(TierRedisKeys.rate("move", "v", "test"), 1000, 1000, 1000);
    assertThat(
            tierRedis
                .move(new MoveArgs(boardId, itemId, tier, key, SUFFIXES, false, roomy, roomy))
                .code())
        .isEqualTo("ok");
  }

  /** 스냅샷을 열어 Redis에 올린다. */
  JsonNode snapshot(String boardId, UUID visitor) throws Exception {
    return ok(call("GET", "/v1/tier-boards/" + boardId, null, visitor, null));
  }

  @Nested
  @DisplayName("만들기")
  class Create {

    @Test
    @DisplayName("같은 방문자 번호로 여러 장 만들고, 회원 토큰이 있으면 주인 계정을 채운다")
    void createsManyPerVisitor() throws Exception {
      UUID owner = UUID.randomUUID();
      UUID member = UUID.randomUUID();
      HttpResponse<String> first =
          call("POST", "/v1/tier-boards", "{\"title\":\" 가을 신작 \"}", owner, null);

      String boardId = ok(first).get("boardId").asString();
      String second = createBoard(owner, "또");
      String memberBoard = createMemberBoard(owner, member, "회원");

      assertThat(boardId).matches("t_[0-9a-f]{32}").isNotEqualTo(second);
      assertThat(first.headers().firstValue("Cache-Control")).contains("no-store");
      assertThat(snapshot(boardId, owner).get("title").asString()).isEqualTo("가을 신작");
      assertThat(ownerMember(boardId)).isNull();
      assertThat(ownerMember(memberBoard)).isEqualTo(member);
    }

    @Test
    @DisplayName("방문자 번호가 없으면 400 visitor-id-required, 제목이 비거나 41자면 400 invalid-request다")
    void validates() throws Exception {
      problem(
          call("POST", "/v1/tier-boards", "{\"title\":\"제목\"}", null, null),
          400,
          "visitor-id-required");
      problem(
          call("POST", "/v1/tier-boards", "{\"title\":\"   \"}", UUID.randomUUID(), null),
          400,
          "invalid-request");
      problem(
          call(
              "POST",
              "/v1/tier-boards",
              "{\"title\":\"" + "가".repeat(41) + "\"}",
              UUID.randomUUID(),
              null),
          400,
          "invalid-request");
    }
  }

  @Nested
  @DisplayName("스냅샷·제목")
  class Snapshot {

    @Test
    @DisplayName("작품 풀 순서의 ACTIVE 작품과 놓인 ARCHIVED 작품을 싣고, 주인이면 isMine이다")
    void buildsSnapshot() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      jdbc.update("UPDATE tier_item SET anime_id = 6 WHERE id = ?", frieren);
      item("삭제", "DELETED");
      long archived = item("보관", "ARCHIVED");
      long dandadan = item("단다단", "ACTIVE");
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner, "가을");
      jdbc.update(
          "INSERT INTO tier_placement (board_id, item_id, tier, sort_key, seq) VALUES (?, ?, 'S',"
              + " 'a0', 1)",
          boardRowId(boardId),
          archived);
      jdbc.update("UPDATE tier_board SET seq = 1 WHERE board_uid = ?", boardId);

      JsonNode mine = snapshot(boardId, owner);
      JsonNode theirs = snapshot(boardId, UUID.randomUUID());

      assertThat(mine.get("isMine").asBoolean()).isTrue();
      assertThat(theirs.get("isMine").asBoolean()).isFalse();
      assertThat(mine.get("seq").asLong()).isEqualTo(1);
      assertThat(mine.get("epoch").asString()).matches("[0-9a-f]{8}");
      assertThat(mine.get("items").valueStream().map(i -> i.get("id").asLong()))
          .containsExactly(frieren, archived, dandadan);
      assertThat(mine.get("items").get(1).get("archived").asBoolean()).isTrue();
      // 어드민이 이은 가이드 작품 ID — 홍보 띠가 쓴다(SPEC 케이스 28).
      assertThat(mine.get("items").get(0).get("animeId").asLong()).isEqualTo(6);
      assertThat(mine.get("items").get(2).get("animeId").isNull()).isTrue();
      assertThat(mine.get("items").get(0).get("posterUrl").asString())
          .endsWith("/posters/%ED%94%84%EB%A6%AC%EB%A0%8C.jpg");
      assertThat(mine.get("placements").get(0).get("itemId").asLong()).isEqualTo(archived);
      assertThat(mine.get("liked").asBoolean()).isFalse();
      assertThat(mine.get("createdAt").asString()).endsWith("Z");
    }

    @Test
    @DisplayName("작품의 첫 방영 연도·분기·인기도를 싣고, 값이 없는 작품은 칸이 null이다")
    void carriesFirstAiredAndPopularity() throws Exception {
      long filled = item("프리렌", "ACTIVE");
      item("단다단", "ACTIVE");
      jdbc.update(
          "UPDATE tier_item SET first_aired_year = 2023, first_aired_quarter = 4, popularity = 1234"
              + " WHERE id = ?",
          filled);
      UUID owner = UUID.randomUUID();

      JsonNode items = snapshot(createBoard(owner, "가을"), owner).get("items");

      assertThat(items.get(0).get("firstAiredYear").asInt()).isEqualTo(2023);
      assertThat(items.get(0).get("firstAiredQuarter").asInt()).isEqualTo(4);
      assertThat(items.get(0).get("popularity").asInt()).isEqualTo(1234);
      assertThat(items.get(1).get("firstAiredYear").isNull()).isTrue();
      assertThat(items.get(1).get("firstAiredQuarter").isNull()).isTrue();
      assertThat(items.get(1).get("popularity").isNull()).isTrue();
    }

    @Test
    @DisplayName("분기는 1~4만, 인기도는 0 이상만 들어간다")
    void rejectsOutOfRangeItemMetadata() {
      long item = item("프리렌", "ACTIVE");

      for (String column :
          List.of("first_aired_quarter = 0", "first_aired_quarter = 5", "popularity = -1")) {
        assertThatThrownBy(
                () -> jdbc.update("UPDATE tier_item SET " + column + " WHERE id = ?", item))
            .as(column)
            .isInstanceOf(DataIntegrityViolationException.class);
      }
      jdbc.update(
          "UPDATE tier_item SET first_aired_quarter = 1, popularity = 0 WHERE id = ?", item);
    }

    @Test
    @DisplayName("큰 스냅샷은 Accept-Encoding: gzip이면 gzip으로 보내고, 없으면 평문이다")
    void gzipsLargeSnapshotWhenAsked() throws Exception {
      for (int index = 0; index < 100; index++) {
        item("작품" + index, "ACTIVE");
      }
      String boardId = createBoard(UUID.randomUUID(), "큰 티어표");
      HttpRequest request =
          HttpRequest.newBuilder(
                  URI.create("http://localhost:" + port + "/v1/tier-boards/" + boardId))
              .header("Accept-Encoding", "gzip")
              .build();

      HttpResponse<byte[]> gzipped =
          HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
      HttpResponse<String> plain = call("GET", "/v1/tier-boards/" + boardId, null, null, null);

      assertThat(gzipped.statusCode()).isEqualTo(200);
      assertThat(gzipped.headers().firstValue("Content-Encoding")).contains("gzip");
      try (GZIPInputStream body = new GZIPInputStream(new ByteArrayInputStream(gzipped.body()))) {
        assertThat(json(new String(body.readAllBytes(), StandardCharsets.UTF_8)).get("items"))
            .hasSize(100);
      }
      assertThat(plain.headers().firstValue("Content-Encoding")).isEmpty();
      assertThat(json(plain.body()).get("items")).hasSize(100);
    }

    @Test
    @DisplayName("모양이 틀리거나 없는 티어표는 404 tier-board-not-found다")
    void notFound() throws Exception {
      problem(call("GET", "/v1/tier-boards/t_bad", null, null, null), 404, "tier-board-not-found");
      problem(
          call("GET", "/v1/tier-boards/t_" + "0".repeat(32), null, null, null),
          404,
          "tier-board-not-found");
    }

    @Test
    @DisplayName("주인은 제목을 바꾸고, 다른 방문자 번호는 403 not-board-owner다")
    void updatesTitle() throws Exception {
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner, "처음");

      JsonNode renamed =
          ok(call("PATCH", "/v1/tier-boards/" + boardId, "{\"title\":\" 바꾼 제목 \"}", owner, null));
      problem(
          call("PATCH", "/v1/tier-boards/" + boardId, "{\"title\":\"남\"}", UUID.randomUUID(), null),
          403,
          "not-board-owner");

      assertThat(renamed.get("title").asString()).isEqualTo("바꾼 제목");
      assertThat(snapshot(boardId, null).get("title").asString()).isEqualTo("바꾼 제목");
    }
  }

  @Nested
  @DisplayName("주인 판정·계정 연동")
  class Ownership {

    boolean isMine(String boardId, UUID visitor, UUID member) throws Exception {
      return ok(call("GET", "/v1/tier-boards/" + boardId, null, visitor, member))
          .get("isMine")
          .asBoolean();
    }

    @Test
    @DisplayName("계정이 찬 티어표는 계정만 주인이고, 같은 방문자 번호도 토큰이 없으면 주인이 아니다")
    void accountBoardIsOwnedByAccount() throws Exception {
      UUID visitor = UUID.randomUUID();
      UUID member = UUID.randomUUID();
      String boardId = createMemberBoard(visitor, member, "회원");

      assertThat(isMine(boardId, UUID.randomUUID(), member)).isTrue();
      assertThat(isMine(boardId, null, member)).isTrue();
      assertThat(isMine(boardId, visitor, null)).isFalse();
      assertThat(isMine(boardId, visitor, UUID.randomUUID())).isFalse();
    }

    @Test
    @DisplayName("계정이 빈 티어표는 같은 방문자 번호가 주인이다")
    void visitorBoardIsOwnedByVisitor() throws Exception {
      UUID visitor = UUID.randomUUID();
      String boardId = createBoard(visitor, "비회원");

      assertThat(isMine(boardId, visitor, null)).isTrue();
      assertThat(isMine(boardId, UUID.randomUUID(), null)).isFalse();
      assertThat(isMine(boardId, UUID.randomUUID(), UUID.randomUUID())).isFalse();
      assertThat(isMine(boardId, null, null)).isFalse();
    }

    @Test
    @DisplayName("제목도 같은 규칙이고, 회원은 방문자 번호 없이 고치며 둘 다 없으면 400이다")
    void titleFollowsOwner() throws Exception {
      UUID visitor = UUID.randomUUID();
      UUID member = UUID.randomUUID();
      String memberBoard = createMemberBoard(visitor, member, "회원");
      String visitorBoard = createBoard(visitor, "비회원");
      String title = "{\"title\":\"바꿈\"}";

      ok(call("PATCH", "/v1/tier-boards/" + memberBoard, title, null, member));
      problem(
          call("PATCH", "/v1/tier-boards/" + memberBoard, title, visitor, null),
          403,
          "not-board-owner");
      problem(
          call("PATCH", "/v1/tier-boards/" + memberBoard, title, visitor, UUID.randomUUID()),
          403,
          "not-board-owner");
      ok(call("PATCH", "/v1/tier-boards/" + visitorBoard, title, visitor, null));
      problem(
          call("PATCH", "/v1/tier-boards/" + visitorBoard, title, null, null),
          400,
          "visitor-id-required");
    }

    @Test
    @DisplayName("회원 토큰과 방문자 번호가 함께 온 스냅샷은 그 번호의 계정 없는 티어표를 전부 연동한다")
    void adoptsOnSnapshot() throws Exception {
      UUID visitor = UUID.randomUUID();
      UUID member = UUID.randomUUID();
      UUID other = UUID.randomUUID();
      String first = createBoard(visitor, "하나");
      String second = createBoard(visitor, "둘");
      String theirs = createMemberBoard(visitor, other, "다른 회원");

      assertThat(isMine(first, visitor, member)).isTrue();

      assertThat(ownerMember(first)).isEqualTo(member);
      assertThat(ownerMember(second)).isEqualTo(member);
      assertThat(ownerMember(theirs)).isEqualTo(other);
      assertThat(isMine(first, visitor, null)).isFalse();
    }

    @Test
    @DisplayName("연동이 실패해도 스냅샷은 200이고 방문자 번호로 주인을 가린다")
    void snapshotSurvivesAdoptFailure() throws Exception {
      UUID visitor = UUID.randomUUID();
      UUID member = UUID.randomUUID();
      String boardId = createBoard(visitor, "하나");
      jdbc.execute(
          "ALTER TABLE tier_board ADD CONSTRAINT ck_test_no_member"
              + " CHECK (owner_member_id IS NULL)");
      try {
        assertThat(isMine(boardId, visitor, member)).isTrue();
        assertThat(ownerMember(boardId)).isNull();
      } finally {
        jdbc.execute("ALTER TABLE tier_board DROP CONSTRAINT ck_test_no_member");
      }
    }

    @Test
    @DisplayName("무효 토큰은 401이고, 같이보기 비회원 토큰은 403 member-required다")
    void rejectsBadTokens() throws Exception {
      UUID visitor = UUID.randomUUID();
      String boardId = createBoard(visitor, "하나");
      String guest = "Bearer " + TestTokens.guestAccess(UUID.randomUUID(), "손님", "000001");
      String title = "{\"title\":\"바꿈\"}";

      for (String[] request :
          new String[][] {
            {"POST", "/v1/tier-boards", title},
            {"GET", "/v1/tier-boards/" + boardId, null},
            {"PATCH", "/v1/tier-boards/" + boardId, title},
            {"GET", "/v1/tier-boards?mine=true", null}
          }) {
        problem(
            send(request[0], request[1], request[2], visitor, "Bearer broken"),
            401,
            "unauthenticated");
        problem(send(request[0], request[1], request[2], visitor, guest), 403, "member-required");
      }
    }
  }

  @Nested
  @DisplayName("내 티어표 목록")
  class Mine {

    List<String> boardIds(HttpResponse<String> response) {
      return ok(response)
          .get("boards")
          .valueStream()
          .map(b -> b.get("boardId").asString())
          .toList();
    }

    @Test
    @DisplayName("비회원은 계정 없는 같은 번호의 티어표만 보고, 둘 다 없으면 400 visitor-id-required다")
    void visitorSeesOwnBoards() throws Exception {
      UUID visitor = UUID.randomUUID();
      String first = createBoard(visitor, "하나");
      String second = createBoard(visitor, "둘");
      createBoard(UUID.randomUUID(), "남");
      createMemberBoard(visitor, UUID.randomUUID(), "계정");

      assertThat(
              boardIds(call("GET", "/v1/tier-boards?mine=true&sort=oldest", null, visitor, null)))
          .containsExactly(first, second);
      problem(
          call("GET", "/v1/tier-boards?mine=true", null, null, null), 400, "visitor-id-required");
    }

    @Test
    @DisplayName("회원은 연동까지 한 뒤 계정의 티어표만 보고, 다른 기기에서도 같은 목록이다")
    void memberSeesAccountBoards() throws Exception {
      UUID visitor = UUID.randomUUID();
      UUID member = UUID.randomUUID();
      String first = createBoard(visitor, "하나");
      String second = createMemberBoard(UUID.randomUUID(), member, "둘");
      createBoard(UUID.randomUUID(), "남");

      assertThat(
              boardIds(call("GET", "/v1/tier-boards?mine=true&sort=oldest", null, visitor, member)))
          .containsExactly(first, second);

      assertThat(ownerMember(first)).isEqualTo(member);
      assertThat(boardIds(call("GET", "/v1/tier-boards?mine=true", null, visitor, null))).isEmpty();
      assertThat(boardIds(call("GET", "/v1/tier-boards?mine=true&sort=oldest", null, null, member)))
          .containsExactly(first, second);
    }

    @Test
    @DisplayName("검색어·정렬·커서가 함께 걸린다")
    void combinesWithSearchAndCursor() throws Exception {
      UUID visitor = UUID.randomUUID();
      String first = createBoard(visitor, "가을 하나");
      createBoard(visitor, "겨울");
      String second = createBoard(visitor, "가을 둘");
      createBoard(UUID.randomUUID(), "가을 남");
      String path = "/v1/tier-boards?mine=true&sort=oldest&size=1&q=%EA%B0%80%EC%9D%84";

      JsonNode page = ok(call("GET", path, null, visitor, null));
      String cursor = page.get("nextCursor").asString();
      JsonNode next = ok(call("GET", path + "&cursor=" + cursor, null, visitor, null));

      assertThat(page.get("boards").get(0).get("boardId").asString()).isEqualTo(first);
      assertThat(next.get("boards").get(0).get("boardId").asString()).isEqualTo(second);
      assertThat(next.get("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("mine이 true·false가 아니면 400 invalid-request다")
    void rejectsMalformedMine() throws Exception {
      problem(
          call("GET", "/v1/tier-boards?mine=maybe", null, UUID.randomUUID(), null),
          400,
          "invalid-request");
    }
  }

  @Nested
  @DisplayName("비공개·잠금")
  class Settings {

    HttpResponse<String> update(String boardId, String body, UUID visitor) throws Exception {
      return call("PATCH", "/v1/tier-boards/" + boardId + "/settings", body, visitor, null);
    }

    List<String> boardIds(String path, UUID visitor) throws Exception {
      return ok(call("GET", path, null, visitor, null))
          .get("boards")
          .valueStream()
          .map(b -> b.get("boardId").asString())
          .toList();
    }

    @Test
    @DisplayName("비공개는 목록·검색에 그대로 나오되 주소는 내 티어표 목록에만 주고, 주소를 알면 누구나 열린다")
    void privateKeepsAddressOutOfList() throws Exception {
      UUID owner = UUID.randomUUID();
      UUID stranger = UUID.randomUUID();
      String hidden = createBoard(owner, "숨은 판");
      String shown = createBoard(owner, "보이는 판");
      ok(update(hidden, "{\"isPrivate\":true}", owner));

      HttpResponse<String> list = call("GET", "/v1/tier-boards?sort=oldest", null, stranger, null);

      JsonNode cards = ok(list).get("boards");
      assertThat(cards).hasSize(2);
      assertThat(cards.get(0).get("title").asString()).isEqualTo("숨은 판");
      assertThat(cards.get(0).get("isPrivate").asBoolean()).isTrue();
      assertThat(cards.get(0).get("boardId").isNull()).isTrue();
      assertThat(cards.get(0).get("listId").asLong()).isPositive();
      assertThat(cards.get(1).get("boardId").asString()).isEqualTo(shown);
      assertThat(list.body()).doesNotContain(hidden);
      for (String path :
          List.of(
              "/v1/tier-boards?sort=oldest&size=1",
              "/v1/tier-boards?q=%EC%88%A8%EC%9D%80",
              "/v1/tier-boards?sort=recommended")) {
        assertThat(call("GET", path, null, null, null).body()).doesNotContain(hidden);
      }

      assertThat(call("GET", "/v1/tier-boards", null, owner, null).body()).doesNotContain(hidden);
      assertThat(boardIds("/v1/tier-boards?mine=true&sort=oldest", owner))
          .containsExactly(hidden, shown);
      JsonNode opened = snapshot(hidden, stranger);
      assertThat(opened.get("isPrivate").asBoolean()).isTrue();
      assertThat(opened.get("isMine").asBoolean()).isFalse();

      ok(update(hidden, "{\"isPrivate\":false}", owner));

      assertThat(boardIds("/v1/tier-boards?sort=oldest", stranger)).containsExactly(hidden, shown);
    }

    @Test
    @DisplayName("계정이 주인인 비공개는 그 계정의 내 티어표 목록에 주소가 나간다")
    void memberOwnerGetsAddress() throws Exception {
      UUID member = UUID.randomUUID();
      String hidden = createMemberBoard(UUID.randomUUID(), member, "회원 판");
      jdbc.update("UPDATE tier_board SET is_private = true WHERE board_uid = ?", hidden);

      assertThat(call("GET", "/v1/tier-boards", null, null, member).body()).doesNotContain(hidden);
      assertThat(call("GET", "/v1/tier-boards?mine=true", null, null, member).body())
          .contains(hidden);
    }

    @Test
    @DisplayName("보낸 값만 바꾸고 안 보낸 값은 그대로 둔다")
    void updatesOnlySentValue() throws Exception {
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner, "판");

      ok(update(boardId, "{\"isPrivate\":true}", owner));
      JsonNode saved = ok(update(boardId, "{\"isLocked\":true}", owner));

      assertThat(saved.get("isPrivate").asBoolean()).isTrue();
      assertThat(saved.get("isLocked").asBoolean()).isTrue();
      assertThat(snapshot(boardId, owner).get("isLocked").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("주인이 아니면 403, 없으면 404, 둘 다 안 보내면 400이다")
    void validates() throws Exception {
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner, "판");

      problem(update(boardId, "{\"isLocked\":true}", UUID.randomUUID()), 403, "not-board-owner");
      problem(update(boardId, "{}", owner), 400, "invalid-request");
      problem(
          update("t_00000000000000000000000000000000", "{\"isLocked\":true}", owner),
          404,
          "tier-board-not-found");
      assertThat(snapshot(boardId, owner).get("isLocked").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("Redis에서 내려간 뒤 잠가도, 다시 올리면 주인까지 옮기지 못한다")
    void lockSurvivesUnload() throws Exception {
      UUID owner = UUID.randomUUID();
      String boardId = createBoard(owner, "판");

      ok(update(boardId, "{\"isLocked\":true}", owner));
      redis.delete(TierRedisKeys.state(boardId));
      snapshot(boardId, owner);

      RateBucket roomy = new RateBucket(TierRedisKeys.rate("move", "v", "test"), 1000, 1000, 1000);
      assertThat(
              tierRedis
                  .move(new MoveArgs(boardId, 1, "S", "a0", SUFFIXES, false, roomy, roomy))
                  .code())
          .isEqualTo("board-locked");
    }
  }

  @Nested
  @DisplayName("지운 티어표")
  class Deleted {

    @Test
    @DisplayName("deleted_at을 찍으면 목록·내 티어표에서 빠지고 어느 경로로도 열리지 않는다")
    void hidesDeletedBoard() throws Exception {
      UUID owner = UUID.randomUUID();
      String gone = createBoard(owner, "지움");
      String kept = createBoard(owner, "남김");
      jdbc.update("UPDATE tier_board SET deleted_at = now() WHERE board_uid = ?", gone);

      for (String path : List.of("/v1/tier-boards", "/v1/tier-boards?mine=true")) {
        assertThat(
                ok(call("GET", path, null, owner, null))
                    .get("boards")
                    .valueStream()
                    .map(b -> b.get("boardId").asString()))
            .containsExactly(kept);
      }
      String board = "/v1/tier-boards/" + gone;
      problem(call("GET", board, null, owner, null), 404, "tier-board-not-found");
      problem(call("PATCH", board, "{\"title\":\"t\"}", owner, null), 404, "tier-board-not-found");
      problem(call("PUT", board + "/like", null, owner, null), 404, "tier-board-not-found");
      problem(call("GET", board + "/comments", null, owner, null), 404, "tier-board-not-found");
      problem(
          call("GET", "/v1/web-pages/event/tierlists/" + gone, null, null, null),
          404,
          "tier-board-not-found");
    }

    @Test
    @DisplayName("지운 티어표가 Redis에 올라 있어도 반영은 그대로 돈다")
    void flushIgnoresDeletion() throws Exception {
      long itemId = item("프리렌", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID(), "지움");
      snapshot(boardId, null);
      move(boardId, itemId, "S", "a0");
      jdbc.update("UPDATE tier_board SET deleted_at = now() WHERE board_uid = ?", boardId);

      assertThat(flusher.flushOnce()).isEqualTo(1);

      assertThat(
              jdbc.queryForObject(
                  "SELECT seq FROM tier_board WHERE board_uid = ?", Long.class, boardId))
          .isEqualTo(1L);
    }
  }

  @Nested
  @DisplayName("목록")
  class Listing {

    @Test
    @DisplayName("최신순 size=2면 첫 쪽 2개와 커서, 둘째 쪽 1개와 nextCursor: null이다")
    void pagesWithCursor() throws Exception {
      String first = createBoard(UUID.randomUUID(), "첫째");
      String second = createBoard(UUID.randomUUID(), "둘째");
      String third = createBoard(UUID.randomUUID(), "셋째");

      JsonNode page = ok(call("GET", "/v1/tier-boards?sort=newest&size=2", null, null, null));
      String cursor = page.get("nextCursor").asString();
      JsonNode next =
          ok(call("GET", "/v1/tier-boards?sort=newest&size=2&cursor=" + cursor, null, null, null));
      JsonNode oldest = ok(call("GET", "/v1/tier-boards?sort=oldest", null, null, null));

      assertThat(page.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(third, second);
      assertThat(next.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(first);
      assertThat(next.get("nextCursor").isNull()).isTrue();
      assertThat(oldest.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(first, second, third);
      assertThat(
              page.get("boards")
                  .get(0)
                  .get("preview")
                  .valueStream()
                  .map(p -> p.get("tier").asString()))
          .containsExactly("S", "A", "B");
    }

    @Test
    @DisplayName("검색어의 %·_는 글자 그대로 찾는다")
    void searchesLiterally() throws Exception {
      String fifty = createBoard(UUID.randomUUID(), "할인 50% 작품");
      createBoard(UUID.randomUUID(), "500편 정주행");
      String underscore = createBoard(UUID.randomUUID(), "a_b 티어");
      createBoard(UUID.randomUUID(), "axb 티어");

      JsonNode percent = ok(call("GET", "/v1/tier-boards?q=50%25", null, null, null));
      JsonNode literal = ok(call("GET", "/v1/tier-boards?q=a_b", null, null, null));

      assertThat(percent.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(fifty);
      assertThat(literal.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(underscore);
    }

    @Test
    @DisplayName("미리보기는 RDS 배치의 S·A·B 줄 앞 4개 포스터다")
    void previews() throws Exception {
      long[] items = new long[6];
      for (int i = 0; i < items.length; i++) {
        items[i] = item("작품" + i, "ACTIVE");
      }
      String busy = createBoard(UUID.randomUUID(), "바쁨");
      snapshot(busy, null);
      for (int i = 0; i < 5; i++) {
        move(busy, items[i], "S", "a" + (char) ('0' + i));
      }
      move(busy, items[5], "B", "a0");
      flusher.flushOnce();

      JsonNode page = ok(call("GET", "/v1/tier-boards", null, null, null));

      JsonNode first = page.get("boards").get(0);
      assertThat(first.get("boardId").asString()).isEqualTo(busy);
      assertThat(first.get("preview").get(0).get("posterUrls")).hasSize(4);
      assertThat(first.get("preview").get(1).get("posterUrls")).isEmpty();
      assertThat(first.get("preview").get(2).get("posterUrls")).hasSize(1);
    }

    @Test
    @DisplayName("추천순은 보는 사람 많은 순, 같으면 좋아요 많은 순이고, size=2 커서가 빠짐·겹침 없이 넘긴다")
    void recommendsByViewersThenLikes() throws Exception {
      // 보는 중인 티어표를 가장 먼저 만든다 — id로도 좋아요로도 앞설 수 없어 보는 사람 수만이 앞세운다.
      String watched = createBoard(UUID.randomUUID(), "보는 중");
      String none = createBoard(UUID.randomUUID(), "좋아요 0");
      String two = createBoard(UUID.randomUUID(), "좋아요 2");
      String one = createBoard(UUID.randomUUID(), "좋아요 1");
      jdbc.update(
          "UPDATE tier_board SET like_count = CASE board_uid WHEN ? THEN 2 WHEN ? THEN 1 ELSE 0 END,"
              + " viewer_count = CASE board_uid WHEN ? THEN 1 ELSE 0 END",
          two,
          one,
          watched);

      JsonNode page = ok(call("GET", "/v1/tier-boards?size=2", null, null, null));
      String cursor = page.get("nextCursor").asString();
      JsonNode next = ok(call("GET", "/v1/tier-boards?size=2&cursor=" + cursor, null, null, null));

      assertThat(page.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(watched, two);
      assertThat(next.get("boards").valueStream().map(b -> b.get("boardId").asString()))
          .containsExactly(one, none);
      assertThat(next.get("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("커서·정렬·쪽 크기·검색어 형식이 틀리면 400이다")
    void validates() throws Exception {
      problem(
          call("GET", "/v1/tier-boards?cursor=bm9wZQ", null, null, null), 400, "invalid-cursor");
      // 추천순 커서에 좋아요 수 l이 없다 — {"v":1,"id":1}
      problem(
          call("GET", "/v1/tier-boards?cursor=eyJ2IjoxLCJpZCI6MX0", null, null, null),
          400,
          "invalid-cursor");
      problem(call("GET", "/v1/tier-boards?size=51", null, null, null), 400, "invalid-request");
      problem(
          call("GET", "/v1/tier-boards?sort=popular", null, null, null), 400, "invalid-request");
      problem(
          call("GET", "/v1/tier-boards?q=" + "가".repeat(41), null, null, null),
          400,
          "invalid-request");
    }
  }

  @Nested
  @DisplayName("반영·정리")
  class Persistence {

    @Test
    @DisplayName("반영은 seq와 S~D 배치를 RDS에 쓰고, 미선정·삭제 작품 행은 넣지 않으며 두 번째는 0행이다")
    void flushes() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      long dandadan = item("단다단", "ACTIVE");
      long deleted = item("삭제", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID(), "반영");
      snapshot(boardId, null);
      move(boardId, frieren, "S", "a0");
      move(boardId, dandadan, "A", "a0");
      move(boardId, dandadan, "U", "");
      move(boardId, deleted, "B", "a0");
      jdbc.update("UPDATE tier_item SET status = 'DELETED' WHERE id = ?", deleted);

      assertThat(flusher.flushOnce()).isEqualTo(1);
      tierRedis.markDirty(List.of(boardId));
      int again = flusher.flushOnce();

      assertThat(again).isZero();
      assertThat(
              jdbc.queryForObject(
                  "SELECT seq FROM tier_board WHERE board_uid = ?", Long.class, boardId))
          .isEqualTo(4);
      List<Map<String, Object>> rows =
          jdbc.queryForList(
              "SELECT item_id, tier, sort_key, seq FROM tier_placement WHERE board_id = ?",
              boardRowId(boardId));
      assertThat(rows).hasSize(1);
      assertThat(rows.getFirst())
          .containsEntry("item_id", frieren)
          .containsEntry("tier", "S")
          .containsEntry("sort_key", "a0")
          .containsEntry("seq", 1L);
    }

    @Test
    @DisplayName("Redis가 비면 다음 스냅샷이 RDS 반영본을 새 epoch로 올린다")
    void resyncsAfterRedisLoss() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      String boardId = createBoard(UUID.randomUUID(), "재적재");
      String before = snapshot(boardId, null).get("epoch").asString();
      move(boardId, frieren, "C", "a0");
      flusher.flushOnce();
      clearTierRedis();

      JsonNode after = snapshot(boardId, null);

      assertThat(after.get("epoch").asString()).isNotEqualTo(before);
      assertThat(after.get("seq").asLong()).isEqualTo(1);
      assertThat(after.get("placements").get(0).get("tier").asString()).isEqualTo("C");
    }

    @Test
    @DisplayName("정리는 반영이 끝난 유휴 티어표를 내리고, seq가 RDS와 다른 것은 dirty에 다시 넣는다")
    void sweeps() throws Exception {
      long frieren = item("프리렌", "ACTIVE");
      String synced = createBoard(UUID.randomUUID(), "끝남");
      String behind = createBoard(UUID.randomUUID(), "밀림");
      snapshot(synced, null);
      snapshot(behind, null);
      move(synced, frieren, "S", "a0");
      move(behind, frieren, "S", "a0");
      flusher.flushOnce();
      jdbc.update("UPDATE tier_board SET seq = 0 WHERE board_uid = ?", behind);
      long idle = System.currentTimeMillis() - Duration.ofMinutes(31).toMillis();
      redis.opsForZSet().add(TierRedisKeys.ACTIVE, synced, idle);
      redis.opsForZSet().add(TierRedisKeys.ACTIVE, behind, idle);

      assertThat(sweeper.sweepOnce()).isEqualTo(1);

      assertThat(redis.hasKey(TierRedisKeys.state(synced))).isFalse();
      assertThat(redis.opsForZSet().score(TierRedisKeys.ACTIVE, synced)).isNull();
      assertThat(redis.hasKey(TierRedisKeys.state(behind))).isTrue();
      assertThat(redis.opsForSet().isMember(TierRedisKeys.DIRTY, behind)).isTrue();
    }

    @Test
    @DisplayName("정리는 보는 사람이 없는데 viewer_count가 남은 티어표를 0으로 맞춘다")
    void reconcilesStaleViewerCount() throws Exception {
      String boardId = createBoard(UUID.randomUUID(), "남은 수");
      jdbc.update("UPDATE tier_board SET viewer_count = 5 WHERE board_uid = ?", boardId);

      sweeper.sweepOnce();

      assertThat(
              jdbc.queryForObject(
                  "SELECT viewer_count FROM tier_board WHERE board_uid = ?",
                  Integer.class,
                  boardId))
          .isZero();
    }
  }

  /** 티어표 키만 지운다 — 레이트리밋 버킷도 함께 지워진다. */
  void clearTierRedis() {
    Set<String> keys = redis.keys("cowatch:tier:*");
    if (keys != null && !keys.isEmpty()) {
      redis.delete(keys);
    }
  }
}
