package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;

import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.LobbySeeds.Seed;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.testsupport.TestTokens;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** 비회원 로비 목록 — 페이지·정렬·필터·작품 후보·항목 필드·캐시 헤더. */
class LobbyListIntegrationTest extends LobbyIntegrationTestSupport {

  @MockitoSpyBean RoomRedisRepository roomRedis;

  /** 시청자 수 i인 방 n개 — 앞의 것이 먼저 생겼다. */
  List<String> seedWithViewers(int count) {
    List<String> ids = seedMany(count, i -> a1("방 " + i));
    for (int i = 0; i < count; i++) {
      viewerCounts.update(ids.get(i), i);
    }
    return ids;
  }

  static JsonNode decodeCursor(String cursor) {
    return JSON.readTree(Base64.getUrlDecoder().decode(cursor));
  }

  static String encodeCursor(JsonNode body) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(body.toString().getBytes(StandardCharsets.UTF_8));
  }

  @Nested
  @DisplayName("첫 페이지")
  class FirstPage {

    @Test
    @DisplayName("인증 없이 시청자 많은 순으로 방 요약을 싣는다")
    void listsForVisitors() {
      String quiet = seed(a1("조용한 방"));
      String busy = seed(a1("3기 정주행").hostedBy(StubFixtures.U1));
      viewerCounts.update(busy, 5);

      MvcTestResult result = lobby();

      assertThat(result).hasStatusOk();
      assertThat(roomIds(result)).containsExactly(busy, quiet);
      JsonNode first = json(result).get("items").get(0);
      assertThat(first.get("title").asString()).isEqualTo("3기 정주행");
      assertThat(first.get("status").asString()).isEqualTo("LIVE");
      assertThat(first.get("visibility").asString()).isEqualTo("PUBLIC");
      assertThat(first.get("endedAt").isNull()).isTrue();
      assertThat(first.get("viewerCount").asLong()).isEqualTo(5);
      assertThat(first.get("anime").get("title").get("ko").asString()).isEqualTo("진격의 거인");
      assertThat(first.get("episodeRange").get("start").get("episode").asInt()).isEqualTo(1);
      assertThat(first.get("episodeRange").get("end").get("episode").asInt()).isEqualTo(12);
      assertThat(first.get("nowEpisode").get("cowatchEpisodeId").asLong()).isEqualTo(4127);
      assertThat(first.get("host").get("userId").asString()).isEqualTo(StubFixtures.U1.toString());
      assertThat(first.get("host").get("nickname").asString()).isEqualTo("민우");
      assertThat(first.get("host").get("nicknameCode").asString()).isEqualTo("001233");
    }

    static List<Arguments> authorizationHeaders() {
      String expired =
          TestTokens.sign(
              TestTokens.LOCAL_SECRET,
              TestTokens.accessClaims(StubFixtures.U1.toString(), Duration.ofMinutes(-5)).build());
      return List.of(
          Arguments.of("서명은 맞고 만료된 토큰", "Bearer " + expired),
          Arguments.of("틀린 토큰", "Bearer not-a-token"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("authorizationHeaders")
    @DisplayName("만료되거나 틀린 인증 헤더가 와도 보지 않고 200이다")
    void ignoresAuthorizationHeader(String label, String authorization) {
      seed(a1("방"));

      MvcTestResult result =
          mvc.get()
              .uri("/v1/visitors/rooms")
              .header(HttpHeaders.AUTHORIZATION, authorization)
              .exchange();

      assertThat(result).hasStatusOk();
      assertThat(json(result)).isEqualTo(json(lobby()));
    }

    @Test
    @DisplayName("시청자 0인 닫힘 대기 방도 목록에 그대로 있다")
    void keepsEmptyRooms() {
      String empty = seed(a1("빈 방"));

      assertThat(roomIds(lobby())).containsExactly(empty);
      assertThat(json(lobby()).get("items").get(0).get("viewerCount").asLong()).isZero();
    }

    @Test
    @DisplayName("시청자 수는 시청자 수 포트가 준 값이고, 그 전에는 0이다")
    void showsViewerCountFromPort() {
      String room = seed(a1("방"));
      assertThat(json(lobby()).get("items").get(0).get("viewerCount").asLong()).isZero();

      viewerCounts.update(room, 3);

      assertThat(json(lobby()).get("items").get(0).get("viewerCount").asLong()).isEqualTo(3);
    }
  }

  @Nested
  @DisplayName("페이지 넘김")
  class Paging {

    @Test
    @DisplayName("최신순 30개는 24개·커서, 6개·커서 없음으로 겹침 없이 이어진다")
    void pagesByCreation() {
      List<String> ids = seedMany(30, i -> a1("방 " + i));

      MvcTestResult first = lobby("sort", "created_at_desc");
      MvcTestResult second = lobby("sort", "created_at_desc", "cursor", nextCursor(first));

      assertThat(roomIds(first)).hasSize(24);
      assertThat(nextCursor(first)).isNotNull();
      assertThat(roomIds(second)).hasSize(6);
      assertThat(nextCursor(second)).isNull();
      List<String> all = new ArrayList<>(roomIds(first));
      all.addAll(roomIds(second));
      assertThat(all).containsExactlyElementsOf(ids.reversed());
    }

    @Test
    @DisplayName("시청자 수가 서로 다른 30개는 적은 순·많은 순 모두 정확한 순서로 24개·6개다")
    void pagesByViewersBothWays() {
      List<String> ids = seedWithViewers(30);

      for (String sort : List.of("viewer_count_asc", "viewer_count_desc")) {
        MvcTestResult first = lobby("sort", sort);
        MvcTestResult second = lobby("sort", sort, "cursor", nextCursor(first));
        assertThat(roomIds(first)).hasSize(24);
        assertThat(roomIds(second)).hasSize(6);
        assertThat(nextCursor(second)).isNull();
        List<String> all = new ArrayList<>(roomIds(first));
        all.addAll(roomIds(second));
        assertThat(all).containsExactlyElementsOf(sort.endsWith("asc") ? ids : ids.reversed());
      }
    }

    @Test
    @DisplayName("24개면 커서가 없고, 23개도 없고, 0개면 빈 목록·총 0이다")
    void boundaries() {
      seedMany(23, i -> a1("방 " + i));
      assertThat(nextCursor(lobby())).isNull();
      seed(a1("스물넷째"));
      MvcTestResult exactly = lobby();
      assertThat(roomIds(exactly)).hasSize(24);
      assertThat(nextCursor(exactly)).isNull();

      MvcTestResult none = lobby("cowatchTitleId", Long.toString(StubFixtures.A2));
      assertThat(roomIds(none)).isEmpty();
      assertThat(total(none)).isZero();
    }

    @Test
    @DisplayName("마지막 방 점수보다 뒤인 커서는 빈 목록·커서 없음으로 200이다")
    void cursorBeyondEnd() {
      seedWithViewers(25);
      ObjectNode cursor = (ObjectNode) decodeCursor(nextCursor(lobby()));
      cursor.put("s", 0L);

      MvcTestResult result = lobby("cursor", encodeCursor(cursor));

      assertThat(result).hasStatusOk();
      assertThat(roomIds(result)).isEmpty();
      assertThat(nextCursor(result)).isNull();
    }

    @Test
    @DisplayName("최신순은 첫 페이지 뒤 새 방이 생겨도 둘째 페이지에 중복·누락이 없다")
    void creationOrderIsStable() {
      List<String> ids = seedMany(30, i -> a1("방 " + i));
      MvcTestResult first = lobby("sort", "created_at_desc");
      String fresh = seed(a1("새 방").createdAt(Instant.now()));

      MvcTestResult second = lobby("sort", "created_at_desc", "cursor", nextCursor(first));

      List<String> all = new ArrayList<>(roomIds(first));
      all.addAll(roomIds(second));
      assertThat(all).containsExactlyElementsOf(ids.reversed()).doesNotContain(fresh);
    }

    @Test
    @DisplayName("시청자순은 커서 위로 올라간 둘째 페이지 방이 빠지고, 커서 아래로 내려간 첫 페이지 방이 겹친다")
    void viewerOrderShifts() {
      List<String> ids = seedWithViewers(30);
      MvcTestResult first = lobby();
      String rising = ids.get(0);
      String falling = ids.get(29);
      viewerCounts.update(rising, 100);
      viewerCounts.update(falling, 0);

      List<String> second = roomIds(lobby("cursor", nextCursor(first)));

      assertThat(roomIds(first)).contains(falling).doesNotContain(rising);
      assertThat(second).doesNotContain(rising).contains(falling);
    }

    @Test
    @DisplayName("시청자 수가 같으면 많은 순은 나중에 생긴 방, 적은 순은 먼저 생긴 방이 앞이다")
    void breaksTiesByCreation() {
      List<String> ids = seedMany(2, i -> a1("방 " + i));

      assertThat(roomIds(lobby("sort", "viewer_count_desc")))
          .containsExactly(ids.get(1), ids.get(0));
      assertThat(roomIds(lobby("sort", "viewer_count_asc")))
          .containsExactly(ids.get(0), ids.get(1));
    }

    @Test
    @DisplayName("요약이 빠진 고아 멤버는 싣지 않지만 훑은 수에 들어 커서가 24번째 멤버 점수이고, 총수는 집합 크기 그대로다")
    void skipsOrphansButCountsThem() {
      List<String> ids = seedWithViewers(25);
      List<String> descending = ids.reversed();
      redis.opsForHash().delete("cowatch:room:lobby:summary", descending.get(2), descending.get(9));

      MvcTestResult result = lobby();

      assertThat(roomIds(result)).hasSize(22).doesNotContain(descending.get(2), descending.get(9));
      Double score = redis.opsForZSet().score("cowatch:room:lobby:viewers:all", descending.get(23));
      assertThat(decodeCursor(nextCursor(result)).get("s").asLong()).isEqualTo(score.longValue());
      assertThat(total(result)).isEqualTo(25);
    }
  }

  @Nested
  @DisplayName("필터")
  class Filters {

    @Test
    @DisplayName("방 종류를 고르면 그 종류만, 없으면 전체다")
    void filtersByVisibility() {
      String open = seed(a1("공개"));
      String locked = seed(a1("비번").privateRoom());

      assertThat(roomIds(lobby("visibility", "PUBLIC"))).containsExactly(open);
      assertThat(roomIds(lobby("visibility", "PRIVATE"))).containsExactly(locked);
      assertThat(roomIds(lobby())).containsExactlyInAnyOrder(open, locked);
    }

    @Test
    @DisplayName("작품과 방 종류를 함께 고르면 그 작품의 공개방만이고, 작품 후보는 열린 방 전체 기준이다")
    void filtersByAnimeAndVisibility() {
      List<String> a1Public = new ArrayList<>();
      for (int i = 0; i < 12; i++) {
        Seed seed = a1("진격 " + i);
        if (i % 3 == 0) {
          seed(seed.privateRoom());
        } else {
          a1Public.add(seed(seed));
        }
      }
      for (int i = 0; i < 18; i++) {
        seed(a1("예시 " + i).onA2());
      }

      MvcTestResult result = lobby("cowatchTitleId", "17", "visibility", "PUBLIC");

      assertThat(roomIds(result)).containsExactlyInAnyOrderElementsOf(a1Public);
      JsonNode animes = json(result).get("facets").get("animes");
      assertThat(animes.get(0).get("cowatchTitleId").asLong()).isEqualTo(StubFixtures.A2);
      assertThat(animes.get(0).get("roomCount").asLong()).isEqualTo(18);
      assertThat(animes.get(1).get("cowatchTitleId").asLong()).isEqualTo(StubFixtures.A1);
      assertThat(animes.get(1).get("roomCount").asLong()).isEqualTo(12);
    }

    @Test
    @DisplayName("작품 후보는 탭·검색어·페이지·작품 필터와 무관하게 같고, 방 수 많은 순·같으면 작품 ID 순이며 방 없는 작품은 없다")
    void facetsAreGlobal() {
      seed(a1("진격 하나"));
      seed(a1("예시 하나").onA2().privateRoom());
      seedMany(25, i -> a1("정주행 " + i));
      seed(a1("예시 둘").onA2());

      JsonNode expected = json(lobby()).get("facets");
      assertThat(expected.get("animes")).hasSize(2);
      JsonNode a1 = expected.get("animes").get(0);
      assertThat(a1.propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "roomCount");
      assertThat(a1.get("cowatchTitleId").asLong()).isEqualTo(17);
      assertThat(a1.get("roomCount").asLong()).isEqualTo(26);
      JsonNode a2 = expected.get("animes").get(1);
      assertThat(a2.get("cowatchTitleId").asLong()).isEqualTo(23);
      assertThat(a2.get("title").get("ko").asString()).isEqualTo("예시 작품");
      assertThat(a2.get("title").get("en").isNull()).isTrue();
      for (MvcTestResult other :
          List.of(
              lobby("visibility", "PRIVATE"),
              lobby("title", "정주행"),
              lobby("cursor", nextCursor(lobby())),
              lobby("cowatchTitleId", "23"))) {
        assertThat(json(other).get("facets")).isEqualTo(expected);
      }
    }

    @Test
    @DisplayName(
        "작품 후보 animeId는 이은 A1이 9, 잇지 않은 A2가 null(키 있음)이고 같은 작품 방 요약의 값과 같으며 작품 집계 값은 {animeId, title{ko, en}}이다")
    void facetsCarryAnimeId() {
      String a1Room = seed(a1("진격"));
      String a2Room = seed(a1("예시").onA2());

      JsonNode animes = json(lobby()).get("facets").get("animes");

      JsonNode a1 = facetOf(animes, StubFixtures.A1);
      JsonNode a2 = facetOf(animes, StubFixtures.A2);
      assertThat(a1.get("animeId").asLong()).isEqualTo(9);
      assertThat(a2.has("animeId")).isTrue();
      assertThat(a2.get("animeId").isNull()).isTrue();
      assertThat(a1.get("animeId")).isEqualTo(summaryAnime(a1Room).get("animeId"));
      assertThat(a2.get("animeId")).isEqualTo(summaryAnime(a2Room).get("animeId"));
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-title", "17"))
          .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":\"Attack on Titan\"}}");
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-title", "23"))
          .isEqualTo("{\"animeId\":null,\"title\":{\"ko\":\"예시 작품\",\"en\":null}}");
    }

    private JsonNode facetOf(JsonNode animes, long cowatchTitleId) {
      for (JsonNode anime : animes) {
        if (anime.get("cowatchTitleId").asLong() == cowatchTitleId) {
          return anime;
        }
      }
      throw new AssertionError("no facet " + cowatchTitleId);
    }

    private JsonNode summaryAnime(String roomId) {
      Object summary = redis.opsForHash().get("cowatch:room:lobby:summary", roomId);
      return JSON.readTree(summary.toString()).get("anime");
    }

    @Test
    @DisplayName("방 수가 같은 작품은 작품 ID가 작은 쪽이 앞이다")
    void facetTieBreak() {
      seed(a1("예시").onA2());
      seed(a1("진격"));

      JsonNode animes = json(lobby()).get("facets").get("animes");

      assertThat(animes.get(0).get("cowatchTitleId").asLong()).isEqualTo(17);
      assertThat(animes.get(1).get("cowatchTitleId").asLong()).isEqualTo(23);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"17", "999"})
    @DisplayName("열린 방이 없는 작품이면 빈 목록·총 0으로 200이다")
    void emptyAnime(String cowatchTitleId) {
      seed(a1("예시").onA2());

      MvcTestResult result = lobby("cowatchTitleId", cowatchTitleId);

      assertThat(result).hasStatusOk();
      assertThat(roomIds(result)).isEmpty();
      assertThat(total(result)).isZero();
    }

    @Test
    @DisplayName("메인 블록 조건은 비번방 없이 시청자 많은 순이고 앞 5개가 곧 블록이다")
    void mainBlock() {
      List<String> open = seedWithViewers(7);
      String locked = seed(a1("비번").privateRoom());
      viewerCounts.update(locked, 99);

      List<String> result = roomIds(lobby("visibility", "PUBLIC", "sort", "viewer_count_desc"));

      assertThat(result).doesNotContain(locked);
      assertThat(result.subList(0, 5)).containsExactlyElementsOf(open.reversed().subList(0, 5));
    }

    @Test
    @DisplayName("공개방이 없으면 메인 블록 조건의 목록은 비어 있다")
    void mainBlockWithoutPublicRooms() {
      seed(a1("비번").privateRoom());

      assertThat(roomIds(lobby("visibility", "PUBLIC", "sort", "viewer_count_desc"))).isEmpty();
    }
  }

  @Nested
  @DisplayName("기본값과 틀린 값")
  class Parameters {

    @Test
    @DisplayName("정렬을 생략하면 시청자 많은 순이다")
    void defaultsToViewersDescending() {
      List<String> ids = seedWithViewers(3);

      assertThat(roomIds(lobby())).containsExactlyElementsOf(ids.reversed());
    }

    @ParameterizedTest(name = "{0}={1}")
    @CsvSource({
      "sort, popular",
      "visibility, public",
      "cowatchTitleId, abc",
      "cowatchTitleId, 0",
      "cowatchTitleId, -3"
    })
    @DisplayName("허용값이 아닌 값은 400 invalid-request이고 캐시하지 않는다")
    void rejectsUnknownValues(String name, String value) {
      MvcTestResult result = lobby(name, value);

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
      assertThat(result.getResponse().getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store");
    }

    @Test
    @DisplayName("값이 빈 파라미터는 없는 것과 같다")
    void treatsEmptyAsAbsent() {
      seedWithViewers(3);

      MvcTestResult result =
          lobby("sort", "", "visibility", "", "cowatchTitleId", "", "title", "", "cursor", "");

      assertThat(result).hasStatusOk();
      assertThat(json(result)).isEqualTo(json(lobby()));
    }
  }

  @Nested
  @DisplayName("항목 필드")
  class Fields {

    @Test
    @DisplayName("항목의 키는 정해진 필드뿐이고 비번방도 같으며, 저장용 키·비밀번호는 없다")
    void exposesOnlyContractFields() {
      seed(a1("진격 방"));
      seed(a1("예시 비번방").onA2().privateRoom());

      JsonNode items = json(lobby()).get("items");

      Set<String> expected =
          Set.of(
              "roomId",
              "title",
              "status",
              "visibility",
              "anime",
              "episodeRange",
              "nowEpisode",
              "host",
              "viewerCount",
              "createdAt",
              "endedAt",
              "scheduledStartsAt",
              "provider");
      for (JsonNode item : items) {
        assertThat(new HashSet<>(item.propertyNames())).isEqualTo(expected);
        assertThat(item.get("anime").propertyNames())
            .containsExactlyInAnyOrder(
                "cowatchTitleId", "animeId", "title", "coverAssetUrl", "bannerAssetUrl");
        assertThat(item.get("anime").get("title").propertyNames())
            .containsExactlyInAnyOrder("ko", "en");
        assertThat(item.get("host").propertyNames())
            .containsExactlyInAnyOrder("userId", "nickname", "nicknameCode");
        assertThat(item.toString())
            .doesNotContain("hash")
            .doesNotContain("joinCode")
            .doesNotContain(LobbySeeds.JOIN_CODE_HASH);
      }
      JsonNode a1 = find(items, "진격 방");
      assertThat(a1.get("anime").get("cowatchTitleId").asLong()).isEqualTo(17);
      assertThat(a1.get("anime").get("animeId").asLong()).isEqualTo(9);
      assertThat(a1.get("anime").get("coverAssetUrl").asString()).startsWith("https://asset.test/");
      assertThat(a1.get("anime").get("bannerAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch/titles/17/banner.jpg");
      JsonNode a2 = find(items, "예시 비번방");
      assertThat(a2.get("visibility").asString()).isEqualTo("PRIVATE");
      assertThat(a2.get("anime").get("cowatchTitleId").asLong()).isEqualTo(23);
      assertThat(a2.get("anime").get("animeId").isNull()).isTrue();
      assertThat(a2.get("anime").get("coverAssetUrl").isNull()).isTrue();
      assertThat(a2.get("anime").get("bannerAssetUrl").isNull()).isTrue();
    }

    @Test
    @DisplayName("배너 키 칸이 없는 배포 전 모양의 요약도 읽고, 배너 주소는 목록용 커버 주소로 대신한다")
    void readsSummaryWrittenBeforeBannerKey() {
      String roomId = seed(a1("배포 전 방"));
      JsonNode written =
          JSON.readTree(
              redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", roomId));
      ((ObjectNode) written.get("anime")).remove("bannerAssetKey");
      redis.opsForHash().put("cowatch:room:lobby:summary", roomId, written.toString());
      assertThat(redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", roomId))
          .contains("\"coverAssetKey\"")
          .doesNotContain("bannerAssetKey");

      assertThat(roomRedis.findSummary(roomId).orElseThrow().anime().bannerAssetKey()).isNull();
      MvcTestResult result = lobby();
      assertThat(result).hasStatusOk();
      JsonNode anime = find(json(result).get("items"), "배포 전 방").get("anime");
      assertThat(anime.get("coverAssetUrl").asString())
          .isEqualTo("https://asset.test/" + StubFixtures.A1_COVER_KEY);
      assertThat(anime.get("bannerAssetUrl").asString())
          .isEqualTo(anime.get("coverAssetUrl").asString());
    }

    private static JsonNode find(JsonNode items, String title) {
      for (JsonNode item : items) {
        if (item.get("title").asString().equals(title)) {
          return item;
        }
      }
      throw new AssertionError("no item titled " + title);
    }
  }

  @Nested
  @DisplayName("캐시와 장애")
  class CacheAndFailure {

    @Test
    @DisplayName("200은 max-age=30, public을 싣는다")
    void cachesSuccess() {
      assertThat(lobby().getResponse().getHeader(HttpHeaders.CACHE_CONTROL))
          .isEqualTo("max-age=30, public");
    }

    @Test
    @DisplayName("Redis가 실패하면 5xx이고 no-store를 싣는다")
    void failsWithoutCaching() {
      doThrow(new RedisSystemException("redis down", new IllegalStateException()))
          .when(roomRedis)
          .lobbyPage(any(), any(), anyInt());

      MvcTestResult result = lobby();

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertThat(result.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL))
          .containsExactly("no-store");
    }

    @Test
    @DisplayName("같은 클라이언트가 짧은 간격으로 200번 불러도 전부 200이다")
    void hasNoRateLimit() {
      seed(a1("방"));

      for (int i = 0; i < 200; i++) {
        assertThat(lobby()).hasStatusOk();
      }
    }
  }

  @Test
  @DisplayName("방 종류 필터는 스냅샷과 같은 대문자 이름만 받는다")
  void acceptsUppercaseVisibilityOnly() {
    assertThat(lobby("visibility", RoomVisibility.PUBLIC.name())).hasStatusOk();
  }
}
