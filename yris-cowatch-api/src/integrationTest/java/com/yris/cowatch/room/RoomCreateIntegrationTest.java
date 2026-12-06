package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.config.EventConfig;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.repository.RoomState;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.room.service.RoomRestorer;
import com.yris.cowatch.room.service.RoomWriter;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** 방 생성. 이용 사건의 출처 판정(web)을 보려고 CORS 목록을 운영 웹 주소로 둔다 — 이 클래스의 요청은 그 밖에 Origin을 싣지 않는다. */
@Import(RoomCreateIntegrationTest.ListenerProbe.class)
@TestPropertySource(properties = "yris.cors.allowed-origins=https://yris.live")
class RoomCreateIntegrationTest extends RoomIntegrationTestSupport {

  @MockitoSpyBean RoomRedisRepository roomRedis;
  @MockitoSpyBean CatalogClient catalog;
  @MockitoSpyBean RoomWriter writer;
  @MockitoSpyBean JoinCodeHasher hasher;
  @Autowired RoomRowRepository rows;
  @Autowired RoomRestorer restorer;
  @Autowired RoomLifecycle lifecycle;
  @Autowired ListenerProbe listenerProbe;
  @Autowired DataSource dataSource;

  /** 고정 방 R1·R2를 끝내 둔다 — 이 클래스는 고정 방을 쓰지 않고, 그 방장 U1·U2도 어느 방의 방장도 아닌 상태에서 방을 만들게. */
  @BeforeEach
  void endFixedRooms() {
    endFixtureRooms(StubFixtures.R1_UID, StubFixtures.R2_UID);
  }

  /** 생성 사건 리스너 둘 — 앞의 것이 예외를 던져도 뒤의 것이 불린다. */
  @TestConfiguration
  static class ListenerProbe {

    final List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
    volatile boolean fail;

    @EventListener
    @Order(1)
    void failing(RoomCreated created) {
      if (fail) {
        calls.add("failing");
        throw new IllegalStateException("listener boom");
      }
    }

    @EventListener
    @Order(2)
    void following(RoomCreated created) {
      calls.add("following");
    }
  }

  @Nested
  @DisplayName("공개방 생성")
  class Creates {

    @Test
    @DisplayName("방장·참여자 U1, 버전 0, 시청자 0의 스냅샷과 RDS 행·Redis 방·로비 집합을 만든다")
    void createsPublicRoom() {
      MvcTestResult result = create(U1, roomBody("3기 정주행", 17, 4127, 4138));

      assertThat(result).hasStatusOk();
      JsonNode room = json(result);
      String roomId = room.get("roomId").asString();
      assertThat(roomId).matches("r_[0-9a-f]{32}");
      assertThat(room.get("status").asString()).isEqualTo("LIVE");
      assertThat(room.get("host").get("userId").asString()).isEqualTo(U1.toString());
      assertThat(room.get("host").get("nickname").asString()).isEqualTo("민우");
      assertThat(room.get("me").get("isHost").asBoolean()).isTrue();
      assertThat(room.get("hostVersion").asLong()).isZero();
      assertThat(room.get("viewerCount").asLong()).isZero();
      assertThat(room.get("episodeRange").get("start"))
          .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4127,\"season\":2,\"episode\":1}"));
      assertThat(room.get("episodeRange").get("end"))
          .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4138,\"season\":2,\"episode\":12}"));
      assertThat(room.get("subscribe")).hasSize(3);
      assertThat(room.get("members").isArray()).isTrue();
      assertThat(room.get("members")).isEmpty();
      assertThat(room.get("memberVersion").asLong()).isZero();

      UUID uid = uidOf(roomId);
      assertThat(
              jdbc.sql(
                      "SELECT cowatch_title_id, start_cowatch_episode_id, end_cowatch_episode_id,"
                          + " host_version, status FROM room WHERE room_uid = :uid")
                  .param("uid", uid)
                  .query()
                  .singleRow())
          .containsEntry("cowatch_title_id", 17L)
          .containsEntry("start_cowatch_episode_id", 4127L)
          .containsEntry("end_cowatch_episode_id", 4138L)
          .containsEntry("host_version", 0L)
          .containsEntry("status", "LIVE");
      assertThat(
              jdbc.sql(
                      "SELECT count(*) FROM room_participation p JOIN room r ON r.id = p.room_id"
                          + " WHERE r.room_uid = :uid AND p.user_uid = :user"
                          + " AND p.joined_at = r.created_at")
                  .param("uid", uid)
                  .param("user", U1)
                  .query(Long.class)
                  .single())
          .isEqualTo(1);

      assertThat(redis.opsForSet().members(members(roomId))).containsExactly(U1.toString());
      assertThat(redis.opsForZSet().score(joinOrder(roomId), U1.toString())).isNotNull();
      JsonNode summary =
          JSON.readTree(
              redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", roomId));
      assertThat(summary.get("nowEpisode").get("cowatchEpisodeId").asLong()).isEqualTo(4127);
      long seq = Long.parseLong((String) redis.opsForHash().get(info(roomId), "lobbySeq"));
      for (String scope : List.of("all", "public", "anime:17", "anime:17:public")) {
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:viewers:" + scope, roomId))
            .isEqualTo((double) (seq % 10_000_000));
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:created:" + scope, roomId))
            .isNotNull();
      }
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-count", "17")).isEqualTo("1");
      assertThat(events.of(RoomCreated.class)).hasSize(1);
      assertThat(events.of(RoomJoined.class)).isEmpty();
    }

    @Test
    @DisplayName("작품 모양 — 스냅샷·생성 사건은 포스터 주소, 요약은 포스터 키를 싣고 한 언어·포스터 없는 작품은 null 그대로다")
    void carriesAnimeShape() {
      String a1 = createA1Room(U1);
      JsonNode a2Room = json(create(U2, roomBody("예시 정주행", 23, 2301, 2303)));

      JsonNode a1Anime = json(get(U1, a1)).get("anime");
      assertThat(a1Anime)
          .isEqualTo(
              JSON.readTree(
                  """
                  {"cowatchTitleId": 17, "animeId": 9,
                   "title": {"ko": "진격의 거인", "en": "Attack on Titan"},
                   "coverAssetUrl": "https://asset.test/cowatch/titles/17/cover.jpg",
                   "bannerAssetUrl": "https://asset.test/cowatch/titles/17/banner.jpg"}
                  """));
      assertThat(events.of(RoomCreated.class).getFirst().room().anime().coverAssetUrl())
          .isEqualTo("https://asset.test/cowatch/titles/17/cover.jpg");
      assertThat(events.of(RoomCreated.class).getFirst().room().anime().bannerAssetUrl())
          .isEqualTo("https://asset.test/cowatch/titles/17/banner.jpg");
      JsonNode summaryAnime =
          JSON.readTree(redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", a1))
              .get("anime");
      assertThat(summaryAnime.has("coverAssetUrl")).isFalse();
      assertThat(summaryAnime.has("bannerAssetUrl")).isFalse();
      assertThat(summaryAnime.get("coverAssetKey").asString())
          .isEqualTo("cowatch/titles/17/cover.jpg");
      assertThat(summaryAnime.get("bannerAssetKey").asString())
          .isEqualTo("cowatch/titles/17/banner.jpg");
      assertThat(summaryAnime.get("animeId").asLong()).isEqualTo(9);
      assertThat(summaryAnime.get("cowatchTitleId").asLong()).isEqualTo(17);
      JsonNode a2SummaryAnime =
          JSON.readTree(
                  redis
                      .<String, String>opsForHash()
                      .get("cowatch:room:lobby:summary", a2Room.get("roomId").asString()))
              .get("anime");
      assertThat(a2SummaryAnime.get("cowatchTitleId").asLong()).isEqualTo(23);
      assertThat(a2SummaryAnime.get("animeId").isNull()).isTrue();
      assertThat(a2SummaryAnime.get("coverAssetKey").isNull()).isTrue();
      assertThat(a2SummaryAnime.get("bannerAssetKey").isNull()).isTrue();

      JsonNode a2Anime = a2Room.get("anime");
      assertThat(a2Anime.get("cowatchTitleId").asLong()).isEqualTo(23);
      assertThat(a2Anime.get("animeId").isNull()).isTrue();
      assertThat(a2Anime.get("title").get("ko").asString()).isEqualTo("예시 작품");
      assertThat(a2Anime.get("title").get("en").isNull()).isTrue();
      assertThat(a2Anime.get("coverAssetUrl").isNull()).isTrue();
      assertThat(a2Anime.get("bannerAssetUrl").isNull()).isTrue();
      assertThat(a2Anime.has("guideSupported")).isFalse();
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-title", "17"))
          .isEqualTo("{\"animeId\":9,\"title\":{\"ko\":\"진격의 거인\",\"en\":\"Attack on Titan\"}}");
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-title", "23"))
          .isEqualTo("{\"animeId\":null,\"title\":{\"ko\":\"예시 작품\",\"en\":null}}");
    }

    @Test
    @DisplayName("배너 주소 — 배너가 있으면 배너, 목록용만 있으면 목록용 주소, 둘 다 없으면 null이고 요약에는 받은 배너 키를 그대로 둔다")
    void carriesBannerWithFallback() {
      SupportedTitle coverOnly =
          new SupportedTitle(
              98,
              null,
              new AnimeTitle("목록용만", null),
              "cowatch-cover/98/cover.aa.img",
              null,
              // 방 만들기는 시작 회차 넷플릭스 링크를 본다(SD-24)
              List.of(
                  new Season(
                      1,
                      List.of(
                          new Episode(
                              9801,
                              null,
                              1,
                              "81009801",
                              "https://www.netflix.com/watch/81009801",
                              "OK",
                              null)))));
      doReturn(Optional.of(coverOnly)).when(catalog).findSupportedTitle(98L);
      String a1 = createA1Room(U1);
      String cover = json(create(U2, roomBody("목록용만", 98, 9801, 9801))).get("roomId").asString();
      String none = json(create(U3, roomBody("포스터 없음", 23, 2301, 2303))).get("roomId").asString();

      assertThat(json(get(U1, a1)).get("anime").get("bannerAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch/titles/17/banner.jpg");
      assertThat(json(get(U2, cover)).get("anime").get("bannerAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch-cover/98/cover.aa.img");
      assertThat(json(get(U3, none)).get("anime").get("bannerAssetUrl").isNull()).isTrue();

      JsonNode items = json(mvc.get().uri("/v1/visitors/rooms").exchange()).get("items");
      assertThat(lobbyAnime(items, a1).get("bannerAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch/titles/17/banner.jpg");
      assertThat(lobbyAnime(items, cover).get("coverAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch-cover/98/cover.aa.img");
      assertThat(lobbyAnime(items, cover).get("bannerAssetUrl").asString())
          .isEqualTo("https://asset.test/cowatch-cover/98/cover.aa.img");
      assertThat(lobbyAnime(items, none).get("bannerAssetUrl").isNull()).isTrue();

      assertThat(summaryAnime(a1).get("bannerAssetKey").asString())
          .isEqualTo("cowatch/titles/17/banner.jpg");
      assertThat(summaryAnime(cover).get("bannerAssetKey").isNull())
          .as("대신 쓴 목록용 키를 저장하지 않는다")
          .isTrue();
      assertThat(summaryAnime(none).get("bannerAssetKey").isNull()).isTrue();
    }

    private JsonNode summaryAnime(String roomId) {
      return JSON.readTree(
              redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", roomId))
          .get("anime");
    }

    private static JsonNode lobbyAnime(JsonNode items, String roomId) {
      for (JsonNode item : items) {
        if (item.get("roomId").asString().equals(roomId)) {
          return item.get("anime");
        }
      }
      throw new AssertionError("로비에 없는 방 " + roomId);
    }

    @Test
    @DisplayName("시작과 끝이 같은 회차면 만든다")
    void allowsSingleEpisode() {
      assertThat(create(U1, roomBody("한 화만", 17, 4127, 4127))).hasStatusOk();
    }

    @Test
    @DisplayName("시즌을 걸친 범위(시즌 2 12화 → 시즌 3 1화)를 만든다")
    void allowsCrossSeason() {
      SupportedTitle twoSeasons =
          new SupportedTitle(
              99,
              null,
              new AnimeTitle("두 시즌", null),
              null,
              null,
              List.of(
                  // 방 만들기는 시작 회차 넷플릭스 링크를 본다(SD-24) — 끝 회차는 링크가 없어도 된다
                  new Season(
                      2,
                      List.of(
                          new Episode(
                              9912,
                              null,
                              12,
                              "81009912",
                              "https://www.netflix.com/watch/81009912",
                              "OK",
                              null))),
                  new Season(3, List.of(new Episode(9901, null, 1, null, null, "OK", null)))));
      doReturn(Optional.of(twoSeasons)).when(catalog).findSupportedTitle(99L);

      assertThat(create(U1, roomBody("걸침", 99, 9912, 9901))).hasStatusOk();
    }

    @Test
    @DisplayName("방제의 앞뒤 공백을 걷어 저장한다")
    void stripsTitle() {
      JsonNode room = json(create(U1, roomBody("  3기 정주행  ", 17, 4127, 4138)));

      assertThat(room.get("title").asString()).isEqualTo("3기 정주행");
      assertThat(
              jdbc.sql("SELECT title FROM room WHERE room_uid = :uid")
                  .param("uid", uidOf(room.get("roomId").asString()))
                  .query(String.class)
                  .single())
          .isEqualTo("3기 정주행");
    }

    @Test
    @DisplayName("링크 없는 회차가 든 잇지 않은 작품으로도 만든다")
    void allowsUnlinkedTitle() {
      JsonNode room = json(create(U1, roomBody("예시", 23, 2301, 2303)));

      assertThat(room.get("anime").get("animeId").isNull()).isTrue();
      assertThat(room.get("episodeRange"))
          .isEqualTo(
              JSON.readTree(
                  """
                  {"start": {"cowatchEpisodeId": 2301, "season": 1, "episode": 1},
                   "end": {"cowatchEpisodeId": 2303, "season": 1, "episode": 3}}
                  """));
    }

    @Test
    @DisplayName("방을 끝낸 뒤에는 다시 만든다")
    void createsAgainAfterEnd() {
      String roomId = createA1Room(U1);
      lifecycle.end(roomId, "EMPTY_TIMEOUT");

      assertThat(create(U1, roomBody("다시", 17, 4127, 4138))).hasStatusOk();
    }
  }

  /**
   * 봇이 연 방 기록 — 표시 이름의 {@code FDH-336 케이스 n}은 {@code
   * yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md} §4 케이스 표 번호다.
   */
  @Nested
  @DisplayName("봇이 연 방")
  class BotRooms {

    private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");

    @Test
    @DisplayName("FDH-336 케이스 10 — 시스템 토큰으로 만들면 200이고 방 행·로비 요약·생성 사건의 봇이 연 방이 참이다")
    void recordsBotRoom() {
      MvcTestResult result =
          createWithToken(
              TestTokens.systemAccess(U3), roomBody("시계 봇 방", 17, 4127, 4138), Map.of());

      assertThat(result).hasStatusOk();
      String roomId = json(result).get("roomId").asString();
      assertThat(createdBySystemRow(roomId)).isTrue();
      JsonNode summary = summaryJson(roomId);
      assertThat(summary.get("createdBySystem").isBoolean()).isTrue();
      assertThat(summary.get("createdBySystem").asBoolean()).isTrue();
      assertThat(events.of(RoomCreated.class))
          .singleElement()
          .satisfies(created -> assertThat(created.createdBySystem()).isTrue());
    }

    @Test
    @DisplayName("FDH-336 케이스 11 — 회원 토큰으로 만들면 방 행·요약·생성 사건이 거짓이고, 응답 본문 칸은 봇이 연 방과 같으며 봇 칸이 없다")
    void recordsMemberRoom() throws Exception {
      MvcTestResult member = create(U3, roomBody("3기 정주행", 17, 4127, 4138));

      assertThat(member).hasStatusOk();
      String roomId = json(member).get("roomId").asString();
      assertThat(createdBySystemRow(roomId)).isFalse();
      JsonNode summary = summaryJson(roomId);
      assertThat(summary.get("createdBySystem").isBoolean()).isTrue();
      assertThat(summary.get("createdBySystem").asBoolean()).isFalse();
      assertThat(events.of(RoomCreated.class))
          .singleElement()
          .satisfies(created -> assertThat(created.createdBySystem()).isFalse());

      MvcTestResult bot =
          createWithToken(
              TestTokens.systemAccess(U4), roomBody("시계 봇 방", 17, 4127, 4138), Map.of());
      assertThat(bot).hasStatusOk();
      List<String> memberFields = new ArrayList<>(json(member).propertyNames());
      List<String> botFields = new ArrayList<>(json(bot).propertyNames());
      assertThat(memberFields).isEqualTo(botFields);
      assertThat(member.getResponse().getContentAsString()).doesNotContain("createdBySystem");
      assertThat(bot.getResponse().getContentAsString()).doesNotContain("createdBySystem");
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 28 — 봇이 연 방·회원이 연 방을 하나씩 만들면 yris.room.created{bot_room=true}·{bot_room=false}가 각"
            + " 1 오른다")
    void tagsCreatedCounter() {
      double bot = counter("yris.room.created", "bot_room", "true");
      double member = counter("yris.room.created", "bot_room", "false");

      createA1BotRoom(U3);
      createA1Room(U4);

      assertThat(counter("yris.room.created", "bot_room", "true")).isEqualTo(bot + 1);
      assertThat(counter("yris.room.created", "bot_room", "false")).isEqualTo(member + 1);
    }

    @Test
    @DisplayName(
        "FDH-336 케이스 8① — 시스템 토큰에 Sec-GPC: 1이면 명령 기록 문맥은 번호 없이 opted_out이고 시스템 표시는 참이다(방 행·사건 줄)")
    void keepsSystemAccountUnderOptOut() {
      try (CapturedLogs logs = usageLogs()) {
        MvcTestResult result =
            createWithToken(
                TestTokens.systemAccess(U3),
                roomBody("거부한 봇 방", 17, 4127, 4138),
                Map.of("X-Yris-Visitor-Id", VISITOR.toString(), "Sec-GPC", "1"));

        assertThat(result).hasStatusOk();
        assertThat(createdBySystemRow(json(result).get("roomId").asString())).isTrue();
        assertThat(usage(logs, "room_create"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("visitor_id", null)
                        .containsEntry("visitor_source", "opted_out")
                        .containsEntry("system_account", true));
      }
    }
  }

  @Nested
  @DisplayName("방제 규칙")
  class TitleRules {

    @Test
    @DisplayName("이모지를 포함해 코드 포인트 50자까지 받고 51자·빈 값·공백만은 400이다")
    void enforcesLength() {
      String fifty = "가".repeat(49) + "😀";

      assertThat(create(UUID.randomUUID(), roomBody(fifty, 17, 4127, 4138))).hasStatusOk();
      for (String bad : List.of(fifty + "가", "", "   ")) {
        MvcTestResult result = create(UUID.randomUUID(), roomBody(bad, 17, 4127, 4138));
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(problemType(result)).isEqualTo("invalid-request");
      }
    }

    @Test
    @DisplayName("줄바꿈이 든 방제는 400이다")
    void rejectsControlCharacters() {
      MvcTestResult result = create(U1, roomBody("3기\n정주행", 17, 4127, 4138));

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
    }
  }

  @Nested
  @DisplayName("작품·회차 검증")
  class CatalogRules {

    @Test
    @DisplayName("지원 목록에 없는 작품과, 이은 우리 작품 ID를 같이보기 ID로 보낸 요청은 422 anime-not-supported다")
    void rejectsUnsupportedTitle() {
      for (long titleId : List.of(404L, 9L)) {
        MvcTestResult result = create(U1, roomBody("없는 작품", titleId, 4127, 4138));
        assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(problemType(result)).isEqualTo("anime-not-supported");
      }
    }

    @Test
    @DisplayName("다른 작품의 회차는 422 episode-range-invalid다")
    void rejectsOtherTitlesEpisode() {
      MvcTestResult result = create(U1, roomBody("섞임", 17, 2301, 4138));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(problemType(result)).isEqualTo("episode-range-invalid");
    }

    @Test
    @DisplayName("끝이 시작보다 앞선 범위(5화 → 1화)는 422 episode-range-invalid다")
    void rejectsReversedRange() {
      MvcTestResult result = create(U1, roomBody("역순", 17, 4131, 4127));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(problemType(result)).isEqualTo("episode-range-invalid");
    }

    @Test
    @DisplayName("작품 조회가 실패하면 5xx이고 잠금·RDS·Redis에 아무것도 남지 않는다")
    void failsWhenCatalogFails() {
      doThrow(new DataAccessResourceFailureException("catalog down"))
          .when(catalog)
          .findSupportedTitle(anyLong());

      MvcTestResult result = create(U3, roomBody("장애", 17, 4127, 4138));

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertThat(redis.hasKey("cowatch:room:create-lock:" + U3)).isFalse();
      assertThat(roomsCreatedBy(U3)).isZero();
      assertThat(redis.opsForHash().size("cowatch:room:lobby:summary")).isZero();
    }
  }

  /** 비번방 생성 본문 — 입장 코드 칸을 그대로 넣는다(없음·null·문자열). */
  static String privateBody(String title, String joinCodeField) {
    return """
        {"title": %s, "visibility": "PRIVATE", "cowatchTitleId": 17,
         "episodeRange": {"startCowatchEpisodeId": 4127, "endCowatchEpisodeId": 4138}%s}
        """
        .formatted(
            JSON.writeValueAsString(title),
            joinCodeField == null ? "" : ", \"joinCode\": " + joinCodeField);
  }

  static String code(String value) {
    return JSON.writeValueAsString(value);
  }

  @Nested
  @DisplayName("비번방 생성")
  @ExtendWith(OutputCaptureExtension.class)
  class PrivateRooms {

    @Test
    @DisplayName("코드를 코스트 10 BCrypt로 해시해 RDS와 Redis에 같은 값을 쓰고, 응답·로비 요약·로그에는 코드도 해시도 없다")
    void createsPrivateRoom(CapturedOutput output) throws Exception {
      MvcTestResult result = create(U1, privateBody("비번방 정주행", code("Abc123")));

      assertThat(result).hasStatusOk();
      String roomId = json(result).get("roomId").asString();
      String hash =
          jdbc.sql("SELECT join_code_hash FROM room WHERE room_uid = :uid")
              .param("uid", uidOf(roomId))
              .query(String.class)
              .single();
      assertThat(hash).startsWith("$2a$10$").isNotEqualTo("Abc123");
      assertThat(redis.opsForHash().get(info(roomId), "joinCodeHash")).isEqualTo(hash);
      assertThat(json(result).get("visibility").asString()).isEqualTo("PRIVATE");
      String response = result.getResponse().getContentAsString();
      String summary =
          redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", roomId).toString();
      for (String text : List.of(response, summary, output.getAll())) {
        assertThat(text).doesNotContain("Abc123").doesNotContain(hash);
      }
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"none", "null", "\"\""})
    @DisplayName("코드가 없거나 null이거나 빈 문자열이면 400 invalid-request이고 아무것도 쓰지 않는다")
    void rejectsMissingCode(String field) {
      MvcTestResult result = create(U3, privateBody("코드 없음", "none".equals(field) ? null : field));

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
      assertThat(roomsCreatedBy(U3)).isZero();
      assertThat(redis.hasKey("cowatch:room:create-lock:" + U3)).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"Ab12", "Abcdefghij1234567890"})
    @DisplayName("4자·20자 코드는 받는다")
    void acceptsBoundaryLengths(String joinCode) {
      assertThat(create(U3, privateBody("경계 코드", code(joinCode)))).hasStatusOk();
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(
        strings = {"ab1", "Abcdefghij12345678901", "abc 12", " Abc123", "abc-12", "１２３４", "한글코드"})
    @DisplayName("3자·21자·공백·앞 공백·기호·전각 숫자·한글 코드는 400이고 응답·로그에 값이 없다")
    void rejectsMalformedCode(String joinCode, CapturedOutput output) throws Exception {
      MvcTestResult result = create(U3, privateBody("형식 위반", code(joinCode)));

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
      assertThat(json(result).get("detail").asString()).isEqualTo("joinCode 형식이 올바르지 않습니다");
      assertThat(result.getResponse().getContentAsString()).doesNotContain(joinCode);
      assertThat(output.getAll()).doesNotContain(joinCode.strip());
      assertThat(roomsCreatedBy(U3)).isZero();
    }

    @Test
    @DisplayName("형식이 틀린 코드와 금칙어 방제가 함께면 형식이 먼저 400이고 해시하지 않는다")
    void formatBeforeModeration() {
      List<Object> lobbyBefore = lobbyCounts();

      MvcTestResult result = create(U3, privateBody("바보 방", code("ab1")));

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
      verify(hasher, never()).hash(any());
      assertThat(roomsCreatedBy(U3)).isZero();
      assertThat(lobbyCounts()).isEqualTo(lobbyBefore);
    }

    @Test
    @DisplayName("방장 방 수 상한이면 409 host-room-limit-reached이고 해시하지 않으며 아무것도 더하지 않는다")
    void hostLimitSkipsHash() {
      createA1Room(U3);
      clearInvocations(hasher);
      List<Object> lobbyBefore = lobbyCounts();

      MvcTestResult result = create(U3, privateBody("두 번째", code("Abc123")));

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("host-room-limit-reached");
      verify(hasher, never()).hash(any());
      assertThat(roomsCreatedBy(U3)).isEqualTo(1);
      assertThat(lobbyCounts()).isEqualTo(lobbyBefore);
    }

    @Test
    @DisplayName("생성 잠금이 잡혀 있으면 409 room-creation-in-progress이고 해시하지 않는다")
    void lockSkipsHash() {
      redis.opsForValue().set("cowatch:room:create-lock:" + U3, "someone-else");
      List<Object> lobbyBefore = lobbyCounts();

      MvcTestResult result = create(U3, privateBody("잠금 중", code("Abc123")));

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-creation-in-progress");
      verify(hasher, never()).hash(any());
      assertThat(roomsCreatedBy(U3)).isZero();
      assertThat(lobbyCounts()).isEqualTo(lobbyBefore);
    }

    @Test
    @DisplayName("금칙어 방제에 정상 코드면 422이고 해시하지 않는다")
    void moderationSkipsHash() {
      MvcTestResult result = create(U3, privateBody("바보 방", code("Abc123")));

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(problemType(result)).isEqualTo("room-title-rejected");
      verify(hasher, never()).hash(any());
    }

    /** 로비 요약 수와 작품 17의 방 수 — 거절된 생성이 Redis에 아무것도 더하지 않았는지 보는 데 쓴다. */
    private List<Object> lobbyCounts() {
      return List.of(
          redis.opsForHash().size("cowatch:room:lobby:summary"),
          String.valueOf(redis.opsForHash().get("cowatch:room:lobby:anime-count", "17")));
    }

    @Test
    @DisplayName("비번방에 정상 코드면 더는 400이 아니라 200이다")
    void privateWithCodeIsAccepted() {
      MvcTestResult result = create(U3, privateBody("t", code("abcd")));

      assertThat(result).hasStatusOk();
      assertThat(json(result).get("visibility").asString()).isEqualTo("PRIVATE");
    }
  }

  @Nested
  @DisplayName("형식 위반")
  class FormatRules {

    private static final String TITLE = "\"title\": \"t\"";
    private static final String PUBLIC = "\"visibility\": \"PUBLIC\"";
    private static final String A1 = "\"cowatchTitleId\": 17";
    private static final String RANGE =
        "\"episodeRange\": {\"startCowatchEpisodeId\": 4127, \"endCowatchEpisodeId\": 4138}";
    private static final String CODE = "\"joinCode\": \"abcd\"";

    static Stream<String> malformedBodies() {
      return Stream.of(
          object(TITLE, A1, RANGE),
          object(TITLE, "\"visibility\": \"SECRET\"", A1, RANGE),
          object(TITLE, PUBLIC, "\"cowatchTitleId\": 0", RANGE),
          object(TITLE, PUBLIC, RANGE),
          object(TITLE, PUBLIC, A1, "\"episodeRange\": {\"startCowatchEpisodeId\": 4127}"),
          object(TITLE, PUBLIC, A1, RANGE, CODE));
    }

    private static String object(String... fields) {
      return "{" + String.join(", ", fields) + "}";
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformedBodies")
    @DisplayName("공개 여부 누락·모르는 값, 작품 0·누락, 끝 회차 누락, 공개방 코드는 400 invalid-request다")
    void rejectsMalformed(String body) {
      MvcTestResult result = create(U1, body);

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("토큰이 없으면 401 unauthenticated다")
    void rejectsAnonymous() {
      MvcTestResult result =
          mvc.post()
              .uri("/v1/rooms")
              .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
              .content(roomBody("익명", 17, 4127, 4138))
              .exchange();

      assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
      assertThat(problemType(result)).isEqualTo("unauthenticated");
    }
  }

  @Nested
  @DisplayName("방장 방 수와 생성 잠금")
  class HostLimit {

    @Test
    @DisplayName("내가 방장인 열린 방이 있으면 409이고 RDS·Redis에 아무것도 더하지 않는다")
    void rejectsSecondHostedRoom() {
      createA1Room(U3);
      long summaries = redis.opsForHash().size("cowatch:room:lobby:summary");

      MvcTestResult result = create(U3, roomBody("둘째", 17, 4127, 4138));

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("host-room-limit-reached");
      assertThat(roomsCreatedBy(U3)).isEqualTo(1);
      assertThat(redis.opsForHash().size("cowatch:room:lobby:summary")).isEqualTo(summaries);
    }

    @Test
    @DisplayName("위임받은 방도 센다 — RDS 방장이 U2인 열린 방이 있으면 U2는 만들 수 없다(로비 요약·Redis와 무관)")
    void countsHandedOverRooms() {
      String roomId = createA1Room(U1);
      join(U2, roomId);
      lifecycle.changeHost(roomId, U2, "GRACE_EXPIRED", 0);
      flushRedis();

      MvcTestResult result = create(U2, roomBody("위임", 17, 4127, 4138));

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("host-room-limit-reached");
      assertThat(liveRoomsHostedBy(U2)).isEqualTo(1);
    }

    @Test
    @DisplayName("미리 확인을 지난 뒤 저장 전에 위임으로 방장이 되면 저장 트랜잭션이 다시 세어 409이고 방 행·잠금이 남지 않는다")
    void recountsInsideTransaction() throws Exception {
      String roomId = createA1Room(U1);
      join(U2, roomId);
      ExecutorService pool = Executors.newSingleThreadExecutor();
      try {
        doAnswer(
                invocation -> {
                  // 생성 트랜잭션과 따로 커밋되는 위임 — 다른 스레드에서 끝까지 기다린다.
                  pool.submit(() -> lifecycle.changeHost(roomId, U2, "GRACE_EXPIRED", 0))
                      .get(10, TimeUnit.SECONDS);
                  return invocation.callRealMethod();
                })
            .when(writer)
            .insertPublicRoom(any(), any(), eq(U2), any(), any());

        MvcTestResult result = create(U2, roomBody("겹침", 17, 4127, 4138));

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(problemType(result)).isEqualTo("host-room-limit-reached");
        assertThat(roomsCreatedBy(U2)).isZero();
        assertThat(liveRoomsHostedBy(U2)).isEqualTo(1);
        assertThat(redis.hasKey("cowatch:room:create-lock:" + U2)).isFalse();
      } finally {
        pool.shutdownNow();
      }
    }

    @Test
    @DisplayName("같은 사람의 생성과 다른 방 방장을 피하는 위임이 사람 잠금에서 함께 기다리면 먼저 잡은 쪽만 통하고 그 사람이 방장인 열린 방은 정확히 하나다")
    void serializesCreateAndHandover() throws Exception {
      String roomId = createA1Room(U1);
      join(U2, roomId);
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try (Connection holder = dataSource.getConnection()) {
        holder.setAutoCommit(false);
        try (PreparedStatement lock =
            holder.prepareStatement(
                "SELECT pg_advisory_xact_lock(hashtextextended('cowatch.room-host:' || ?, 0))")) {
          lock.setString(1, U2.toString());
          lock.execute();
        }
        Future<MvcTestResult> created =
            pool.submit(() -> create(U2, roomBody("겹침", 17, 4127, 4138)));
        Future<HostChangeResult> handover =
            pool.submit(
                () -> lifecycle.changeHostUnlessHostingElsewhere(roomId, U2, "GRACE_EXPIRED", 0));
        // 먼저 온 쪽이 잠금을 기다리기 시작하면, 늦은 쪽은 짧게만 기다리고 바로 푼다 — 먼저 온 쪽의 대기가 쿼리 시간 제한(2초)에 닿지 않게.
        // 늦은 쪽이 아직 오지 않았어도 앞쪽 커밋 뒤에 잠금을 잡으므로 결과는 같다.
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> advisoryWaiters() >= 1);
        try {
          Awaitility.await().atMost(Duration.ofSeconds(1)).until(() -> advisoryWaiters() >= 2);
        } catch (ConditionTimeoutException lateSecond) {
          // 늦은 쪽은 잠금 해제 뒤에 줄을 선다.
        }
        holder.rollback();

        MvcTestResult createResult = created.get(10, TimeUnit.SECONDS);
        HostChangeResult handoverResult = handover.get(10, TimeUnit.SECONDS);
        if (createResult.getResponse().getStatus() == 200) {
          assertThat(handoverResult.outcome()).isEqualTo(HostChangeResult.Outcome.HOST_ELSEWHERE);
        } else {
          assertThat(createResult).hasStatus(HttpStatus.CONFLICT);
          assertThat(problemType(createResult)).isEqualTo("host-room-limit-reached");
          assertThat(handoverResult.outcome()).isEqualTo(HostChangeResult.Outcome.CHANGED);
        }
        assertThat(liveRoomsHostedBy(U2)).isEqualTo(1);
      } finally {
        pool.shutdownNow();
      }
    }

    @Test
    @DisplayName("첫 생성이 RDS에 쓰는 동안 들어온 같은 사용자의 둘째 생성은 409 room-creation-in-progress이고 방은 하나다")
    void serializesConcurrentCreates() throws Exception {
      CountDownLatch firstInside = new CountDownLatch(1);
      CountDownLatch releaseFirst = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                firstInside.countDown();
                assertThat(releaseFirst.await(10, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
              })
          .when(writer)
          .insertPublicRoom(any(), any(), eq(U3), any(), any());
      ExecutorService pool = Executors.newSingleThreadExecutor();
      try {
        Future<MvcTestResult> first = pool.submit(() -> create(U3, roomBody("동시", 17, 4127, 4138)));
        // 첫 요청이 잠금을 쥐고 RDS 쓰기에 들어간 순간에 둘째 요청을 보낸다.
        assertThat(firstInside.await(10, TimeUnit.SECONDS)).isTrue();

        MvcTestResult second = create(U3, roomBody("동시", 17, 4127, 4138));
        releaseFirst.countDown();

        assertThat(second).hasStatus(HttpStatus.CONFLICT);
        assertThat(problemType(second)).isEqualTo("room-creation-in-progress");
        assertThat(first.get(10, TimeUnit.SECONDS)).hasStatusOk();
        assertThat(roomsCreatedBy(U3)).isEqualTo(1);
      } finally {
        releaseFirst.countDown();
        pool.shutdownNow();
      }
    }

    @Test
    @DisplayName("다른 토큰이 잡은 잠금이 있으면 409이고 남의 잠금은 풀지 않는다")
    void respectsForeignLock() {
      redis.opsForValue().set("cowatch:room:create-lock:" + U3, "someone-else");

      MvcTestResult result = create(U3, roomBody("잠금", 17, 4127, 4138));

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-creation-in-progress");
      assertThat(redis.opsForValue().get("cowatch:room:create-lock:" + U3))
          .isEqualTo("someone-else");
      assertThat(roomsCreatedBy(U3)).isZero();
    }
  }

  @Nested
  @DisplayName("부분 실패")
  class PartialFailures {

    @Test
    @DisplayName("커밋 뒤 생성 스크립트 전에 다른 요청이 먼저 되살렸으면 오류 없이 200이고 사건은 한 번이다")
    void toleratesEarlyRestore() {
      doAnswer(
              invocation -> {
                RoomState state = invocation.getArgument(0);
                restorer.restore(rows.find(uidOf(state.roomId())).orElseThrow(), "test");
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .create(any(), any(), any());

      MvcTestResult result = create(U1, roomBody("먼저 복구", 17, 4127, 4138));

      assertThat(result).hasStatusOk();
      String roomId = json(result).get("roomId").asString();
      assertThat(json(result).get("me").get("isHost").asBoolean()).isTrue();
      assertThat(events.of(RoomCreated.class)).hasSize(1);
      assertThat(redis.hasKey("cowatch:room:create-lock:" + U1)).isFalse();
      assertThat(redis.opsForHash().get(info(roomId), "lobbySeq")).isEqualTo("1");
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-count", "17")).isEqualTo("1");
    }

    @Test
    @DisplayName("Redis 생성 스크립트가 실패하면 5xx이고 RDS 행은 남으며, 뒤이은 단건 조회가 되살려 200이다")
    void keepsRowsWhenRedisFails() {
      doThrow(new RedisSystemException("script failed", new IllegalStateException()))
          .when(roomRedis)
          .create(any(), any(), any());

      MvcTestResult result = create(U5, roomBody("레디스 실패", 17, 4127, 4138));

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertThat(events.of(RoomCreated.class)).isEmpty();
      assertThat(redis.hasKey("cowatch:room:create-lock:" + U5)).isFalse();
      String roomId =
          "r_"
              + jdbc.sql("SELECT room_uid FROM room WHERE created_by = :u")
                  .param("u", U5)
                  .query(UUID.class)
                  .single()
                  .toString()
                  .replace("-", "");
      assertThat(
              jdbc.sql("SELECT count(*) FROM room_participation WHERE user_uid = :u")
                  .param("u", U5)
                  .query(Long.class)
                  .single())
          .isEqualTo(1);

      MvcTestResult restored = get(U5, roomId);
      assertThat(restored).hasStatusOk();
      assertThat(json(restored).get("me").get("isHost").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("RDS 쓰기가 실패하면 5xx이고 Redis에 아무것도 쓰지 않으며 잠금을 푼다")
    void writesNothingWhenDatabaseFails() {
      doThrow(new DataAccessResourceFailureException("db down"))
          .when(writer)
          .insertPublicRoom(any(), any(), any(), any(), any());

      MvcTestResult result = create(U3, roomBody("DB 실패", 17, 4127, 4138));

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
      assertThat(redis.opsForHash().size("cowatch:room:lobby:summary")).isZero();
      assertThat(redis.keys("cowatch:room:room:*")).isEmpty();
      assertThat(redis.hasKey("cowatch:room:create-lock:" + U3)).isFalse();
    }

    @Test
    @DisplayName("생성 사건 리스너가 예외를 던져도 생성은 200이고 다음 리스너가 돌며 ERROR 로그가 남는다")
    void isolatesListenerFailure() {
      listenerProbe.calls.clear();
      listenerProbe.fail = true;
      try (CapturedLogs logs = CapturedLogs.of(EventConfig.class)) {
        MvcTestResult result = create(U1, roomBody("리스너", 17, 4127, 4138));

        assertThat(result).hasStatusOk();
        assertThat(listenerProbe.calls).containsExactly("failing", "following");
        assertThat(logs.errors()).isNotEmpty();
      } finally {
        listenerProbe.fail = false;
      }
    }
  }

  @Nested
  @DisplayName("판정 로그")
  class Logging {

    @Test
    @DisplayName("생성·입장 판정마다 room.create·room.join 한 줄을 남기고 방제·토큰을 싣지 않는다")
    void logsDecisionsWithoutSecrets() {
      try (CapturedLogs logs = CapturedLogs.of(RoomCommandService.class)) {
        String roomId = createA1Room(U1);
        join(U2, roomId);

        List<CapturedLogs.Event> decisions =
            logs.events().stream()
                .filter(e -> e.message().equals("room.create") || e.message().equals("room.join"))
                .toList();
        assertThat(decisions)
            .extracting(CapturedLogs.Event::message)
            .containsExactly("room.create", "room.join");
        assertThat(decisions.get(0).keyValues())
            .containsEntry("roomId", roomId)
            .containsEntry("userId", U1)
            .containsEntry("result", "CREATED");
        assertThat(decisions.get(1).keyValues()).containsEntry("result", "NEW");
        for (CapturedLogs.Event event : logs.events()) {
          assertThat(event.message()).doesNotContain("3기 정주행").doesNotContain("eyJ");
          assertThat(event.keyValues().values().toString())
              .doesNotContain("3기 정주행")
              .doesNotContain("eyJ");
        }
      }
    }
  }

  @Nested
  @DisplayName("이용 사건")
  class UsageEvents {

    private static final UUID VISITOR = UUID.fromString("0f8c2b1e-4a5d-4c3b-9e7f-112233445566");

    @Test
    @DisplayName("웹 Origin·유효 번호로 공개방을 만들면 room_create 한 줄 — 번호·header·web·작품·이은 가이드 작품·public")
    void recordsCreate() {
      try (CapturedLogs logs = usageLogs()) {
        MvcTestResult result =
            create(
                U3,
                roomBody("3기 정주행", 17, 4127, 4138),
                Map.of(
                    "X-Yris-Visitor-Id",
                    VISITOR.toString(),
                    HttpHeaders.ORIGIN,
                    "https://yris.live"));

        assertThat(result).hasStatusOk();
        assertThat(usage(logs, "room_create"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("action", "cowatch")
                        .containsEntry("category", "room_create")
                        .containsEntry("visitor_id", VISITOR.toString())
                        .containsEntry("visitor_source", "header")
                        .containsEntry("logged_in", true)
                        .containsEntry("client", "web")
                        .containsEntry("cowatch_title_id", 17L)
                        .containsEntry("anime_id", 9L)
                        .containsEntry("visibility", "public")
                        .containsKey("event_id"));
        assertThat(logs.events())
            .extracting(CapturedLogs.Event::message)
            .containsExactly("cowatch.room_create");
      }
    }

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"없음", "abc"})
    @DisplayName("번호 헤더가 없거나 형식이 틀리면 200이고 번호·출처 칸은 null로 남는다(키는 있음)")
    void recordsWithoutVisitor(String header) {
      try (CapturedLogs logs = usageLogs()) {
        MvcTestResult result =
            "없음".equals(header)
                ? create(U3, roomBody("번호 없음", 17, 4127, 4138))
                : create(
                    U3, roomBody("번호 틀림", 17, 4127, 4138), Map.of("X-Yris-Visitor-Id", header));

        assertThat(result).hasStatusOk();
        assertThat(usage(logs, "room_create"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("visitor_id", null)
                        .containsEntry("visitor_source", null)
                        .containsEntry("client", null)
                        .containsEntry("cowatch_title_id", 17L));
      }
    }

    @Test
    @DisplayName("비번방은 visibility=private다")
    void recordsPrivateRoom() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(create(U3, privateBody("비번방", code("Abc123")))).hasStatusOk();

        assertThat(usage(logs, "room_create"))
            .singleElement()
            .satisfies(line -> assertThat(line).containsEntry("visibility", "private"));
      }
    }

    @Test
    @DisplayName("가이드 작품에 잇지 않은 작품이면 anime_id null, cowatch_title_id는 숫자다")
    void recordsUnlinkedTitle() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(create(U3, roomBody("예시", 23, 2301, 2303))).hasStatusOk();

        assertThat(usage(logs, "room_create"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("anime_id", null)
                        .containsEntry("cowatch_title_id", 23L));
      }
    }

    @Test
    @DisplayName("유효 번호에 Sec-GPC: 1이면 200이고 번호 없이 opted_out — 나머지 칸은 그대로다")
    void recordsGpcOptOut() {
      try (CapturedLogs logs = usageLogs()) {
        MvcTestResult result =
            create(
                U3,
                roomBody("거부", 17, 4127, 4138),
                Map.of(
                    "X-Yris-Visitor-Id",
                    VISITOR.toString(),
                    "Sec-GPC",
                    "1",
                    HttpHeaders.ORIGIN,
                    "https://yris.live"));

        assertThat(result).hasStatusOk();
        assertThat(usage(logs, "room_create"))
            .singleElement()
            .satisfies(
                line ->
                    assertThat(line)
                        .containsEntry("visitor_id", null)
                        .containsEntry("visitor_source", "opted_out")
                        .containsEntry("client", "web")
                        .containsEntry("anime_id", 9L)
                        .containsEntry("visibility", "public"));
      }
    }

    @Test
    @DisplayName("생성이 실패하면 사건 줄이 없고 room.create의 result는 기존 그대로다")
    void skipsFailures() {
      createA1Room(U2);
      redis.opsForValue().set("cowatch:room:create-lock:" + U1, "someone-else");
      try (CapturedLogs logs = usageLogs();
          CapturedLogs decisions = CapturedLogs.of(RoomCommandService.class)) {
        assertThat(problemType(create(U3, roomBody("없는 작품", 404, 4127, 4138))))
            .isEqualTo("anime-not-supported");
        assertThat(problemType(create(U3, roomBody("섞임", 17, 2301, 4138))))
            .isEqualTo("episode-range-invalid");
        assertThat(problemType(create(U2, roomBody("두 번째", 17, 4127, 4138))))
            .isEqualTo("host-room-limit-reached");
        assertThat(problemType(create(U1, roomBody("잠금 중", 17, 4127, 4138))))
            .isEqualTo("room-creation-in-progress");
        assertThat(problemType(create(U3, privateBody("형식", code("ab1")))))
            .isEqualTo("invalid-request");

        assertThat(logs.events()).isEmpty();
        assertThat(
                decisions.events().stream()
                    .filter(e -> e.message().equals("room.create"))
                    .map(e -> e.keyValues().get("result")))
            .containsExactly(
                "anime-not-supported",
                "episode-range-invalid",
                "host-room-limit-reached",
                "room-creation-in-progress",
                "FORMAT_INVALID");
      }
    }

    @Test
    @DisplayName("토큰이 없으면 401이고 생성·입장 사건 줄이 없다")
    void skipsAnonymous() {
      try (CapturedLogs logs = usageLogs()) {
        assertThat(
                mvc.post()
                    .uri("/v1/rooms")
                    .header("X-Yris-Visitor-Id", VISITOR.toString())
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content(roomBody("익명", 17, 4127, 4138))
                    .exchange())
            .hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(
                mvc.post()
                    .uri("/v1/rooms/{roomId}/join", com.yris.cowatch.common.stub.StubFixtures.R1)
                    .header("X-Yris-Visitor-Id", VISITOR.toString())
                    .exchange())
            .hasStatus(HttpStatus.UNAUTHORIZED);

        assertThat(logs.events()).isEmpty();
      }
    }

    @Test
    @DisplayName("사건 줄은 yris.event에만 있고, 운영 로그(room.*)는 그 로거를 쓰지 않는다")
    void separatesFromOperationalLogs() {
      try (CapturedLogs all = CapturedLogs.root()) {
        String roomId = createA1Room(U3);
        join(U2, roomId);

        List<CapturedLogs.Event> usageLines =
            all.events().stream().filter(e -> e.loggerName().equals("yris.event")).toList();
        assertThat(usageLines)
            .extracting(CapturedLogs.Event::message)
            .containsExactly("cowatch.room_create", "cowatch.room_join");
        assertThat(
                all.events().stream()
                    .filter(
                        e -> e.message().startsWith("room.") || e.keyValues().containsKey("event")))
            .isNotEmpty()
            .allSatisfy(e -> assertThat(e.loggerName()).isNotEqualTo("yris.event"));
      }
    }
  }

  private long liveRoomsHostedBy(UUID user) {
    return jdbc.sql("SELECT count(*) FROM room WHERE host_uid = :u AND status = 'LIVE'")
        .param("u", user)
        .query(Long.class)
        .single();
  }

  private long roomsCreatedBy(UUID user) {
    return jdbc.sql("SELECT count(*) FROM room WHERE created_by = :u AND status = 'LIVE'")
        .param("u", user)
        .query(Long.class)
        .single();
  }

  private long advisoryWaiters() {
    return jdbc.sql("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted")
        .query(Long.class)
        .single();
  }
}
