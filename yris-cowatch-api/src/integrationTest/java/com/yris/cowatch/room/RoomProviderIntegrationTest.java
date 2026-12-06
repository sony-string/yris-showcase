package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.Episode;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.catalog.Season;
import com.yris.cowatch.common.catalog.SupportedTitle;
import com.yris.cowatch.common.event.RoomCreated;
import com.yris.cowatch.common.stub.FixedCatalogClient;
import com.yris.cowatch.common.stub.StubFixtures;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/**
 * 방 OTT — 방 만들기 요청 {@code provider}부터 방 행·Redis 방 상태·로비 요약·스냅샷·로비 카드·복구까지. 표시 이름의 {@code FDH-409
 * 케이스 n}은 {@code yris-docs/story/fdh-409-같이보기-tving-지원/fdh-410-tving-계약-db/spec.md} §4 케이스 표 번호다.
 *
 * <p>작품 조회는 {@code stub}의 가짜(A1은 넷플릭스·TVING·쿠팡플레이 링크, A2는 넷플릭스만)를 스파이로 감싼다. A1-T5는 그 A1에서 4131(5화)의
 * TVING 링크만 뺀 가짜 조회다.
 */
class RoomProviderIntegrationTest extends RoomIntegrationTestSupport {

  @MockitoSpyBean CatalogClient catalog;

  /** 고정 방 R1·R2를 끝내 둔다 — 그 방장 U1·U2가 방을 더 만들 수 있게. */
  @BeforeEach
  void endFixedRooms() {
    endFixtureRooms(StubFixtures.R1_UID, StubFixtures.R2_UID);
  }

  private static String body(
      String visibility, long titleId, long start, long end, String provider, String joinCode) {
    return """
        {"title": "OTT 시험 방", "visibility": "%s", "cowatchTitleId": %d,
         "episodeRange": {"startCowatchEpisodeId": %d, "endCowatchEpisodeId": %d}%s%s}
        """
        .formatted(
            visibility,
            titleId,
            start,
            end,
            provider == null ? "" : ", \"provider\": " + provider,
            joinCode == null ? "" : ", \"joinCode\": \"" + joinCode + "\"");
  }

  private static String publicBody(long titleId, long start, long end, String provider) {
    return body("PUBLIC", titleId, start, end, provider, null);
  }

  /** 방 P — U1이 TVING으로 A1 4127~4130을 연 공개방. */
  private String roomP() {
    MvcTestResult result = create(U1, publicBody(17, 4127, 4130, "\"TVING\""));
    assertThat(result).hasStatusOk();
    return json(result).get("roomId").asString();
  }

  /** 방 Q — U2가 provider 없이 같은 범위로 연 공개방. */
  private String roomQ() {
    MvcTestResult result = create(U2, publicBody(17, 4127, 4130, null));
    assertThat(result).hasStatusOk();
    return json(result).get("roomId").asString();
  }

  private String rowProvider(String roomId) {
    return jdbc.sql("SELECT provider FROM room WHERE room_uid = :uid")
        .param("uid", uidOf(roomId))
        .query(String.class)
        .single();
  }

  /** A1에서 4131(5화)의 TVING 링크만 뺀 작품 — A1-T5. */
  private void useA1WithoutFifthTving() {
    SupportedTitle a1 = new FixedCatalogClient().findSupportedTitle(StubFixtures.A1).orElseThrow();
    List<Episode> episodes =
        a1.seasons().getFirst().episodes().stream()
            .map(
                e ->
                    e.cowatchEpisodeId() != 4131
                        ? e
                        : new Episode(
                            e.cowatchEpisodeId(),
                            e.episodeId(),
                            e.number(),
                            e.netflixVideoId(),
                            e.netflixUrl(),
                            e.urlStatus(),
                            e.runtimeSec(),
                            e.links().stream()
                                .filter(link -> link.provider() != OttProvider.TVING)
                                .toList()))
            .toList();
    doReturn(
            Optional.of(
                new SupportedTitle(
                    a1.cowatchTitleId(),
                    a1.animeId(),
                    a1.title(),
                    a1.coverAssetKey(),
                    a1.bannerAssetKey(),
                    List.of(new Season(a1.seasons().getFirst().number(), episodes)))))
        .when(catalog)
        .findSupportedTitle(StubFixtures.A1);
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 27 — provider 없이 연 방 Q는 200, 응답·방 행·방 상태 hash·로비 요약 모두 NETFLIX이고 생성 사건 스냅샷도"
          + " NETFLIX다")
  void defaultsToNetflix() {
    String q = roomQ();

    assertThat(json(get(U2, q)).get("provider").asString()).isEqualTo("NETFLIX");
    assertThat(rowProvider(q)).isEqualTo("NETFLIX");
    assertThat(redis.opsForHash().get(info(q), "provider")).isEqualTo("NETFLIX");
    assertThat(summaryJson(q).get("provider").asString()).isEqualTo("NETFLIX");
    assertThat(events.of(RoomCreated.class))
        .singleElement()
        .satisfies(created -> assertThat(created.room().provider()).isEqualTo(OttProvider.NETFLIX));
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 28 — TVING으로 연 방 P는 200, 응답·방 행·방 상태 hash·로비 요약·생성 사건 스냅샷이 TVING이다(sync.ott는 싱크 통합"
          + " 시험)")
  void createsTvingRoom() {
    MvcTestResult result = create(U1, publicBody(17, 4127, 4130, "\"TVING\""));

    assertThat(result).hasStatusOk();
    String p = json(result).get("roomId").asString();
    assertThat(json(result).get("provider").asString()).isEqualTo("TVING");
    assertThat(rowProvider(p)).isEqualTo("TVING");
    assertThat(redis.opsForHash().get(info(p), "provider")).isEqualTo("TVING");
    assertThat(summaryJson(p).get("provider").asString()).isEqualTo("TVING");
    assertThat(events.of(RoomCreated.class))
        .singleElement()
        .satisfies(created -> assertThat(created.room().provider()).isEqualTo(OttProvider.TVING));
  }

  @Test
  @DisplayName("FDH-409 케이스 31 — TVING 링크가 없는 A2를 TVING으로 열면 422 episode-range-invalid이고 방 행이 없다")
  void rejectsTitleWithoutTving() {
    MvcTestResult result = create(U1, publicBody(23, 2301, 2303, "\"TVING\""));

    assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(problemType(result)).isEqualTo("episode-range-invalid");
    assertThat(
            jdbc.sql("SELECT count(*) FROM room WHERE status = 'LIVE'").query(Long.class).single())
        .as("고정 방 R1·R2는 끝냈고 새 방 없음")
        .isZero();
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 32 — A1-T5를 TVING으로 4131~4133 열면 시작 회차에 링크가 없어 422, 4130~4133은 가운데 4131이 비어도 200이다")
  void checksOnlyStartEpisode() {
    useA1WithoutFifthTving();

    MvcTestResult startsEmpty = create(U1, publicBody(17, 4131, 4133, "\"TVING\""));
    MvcTestResult middleEmpty = create(U1, publicBody(17, 4130, 4133, "\"TVING\""));

    assertThat(startsEmpty).hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(problemType(startsEmpty)).isEqualTo("episode-range-invalid");
    assertThat(middleEmpty).hasStatusOk();
    assertThat(json(middleEmpty).get("provider").asString()).isEqualTo("TVING");
  }

  @Test
  @DisplayName(
      "FDH-409 케이스 33 — provider 없이 A2 2302~2303은 시작 회차에 넷플릭스 링크가 없어 422, 2301~2303은 200이다(SC-1 예외, SD-24)")
  void checksNetflixStartEpisode() {
    MvcTestResult startsEmpty = create(U1, publicBody(23, 2302, 2303, null));
    MvcTestResult linked = create(U1, publicBody(23, 2301, 2303, null));

    assertThat(startsEmpty).hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(problemType(startsEmpty)).isEqualTo("episode-range-invalid");
    assertThat(linked).hasStatusOk();
  }

  @Test
  @DisplayName("FDH-409 케이스 35 — 비참여자 U2가 TVING 비번방을 단건 조회하면 가린 응답에도 provider TVING, sync null이다")
  void maskedSnapshotCarriesProvider() {
    MvcTestResult created =
        create(U1, body("PRIVATE", 17, 4127, 4130, "\"TVING\"", StubFixtures.R2_JOIN_CODE));
    assertThat(created).hasStatusOk();
    String roomId = json(created).get("roomId").asString();

    JsonNode masked = json(get(U2, roomId));

    assertThat(masked.get("me").isNull()).as("가린 응답").isTrue();
    assertThat(masked.get("hostVersion").isNull()).isTrue();
    assertThat(masked.get("provider").asString()).isEqualTo("TVING");
    assertThat(masked.get("sync").isNull()).isTrue();
  }

  @Test
  @DisplayName("FDH-409 케이스 36 — 방 P를 끝낸 뒤 조회하면 ENDED이고 provider는 방 행의 TVING이다")
  void endedSnapshotReadsRow() {
    String p = roomP();

    assertThat(
            mvc.post()
                .uri("/stub/rooms/{roomId}/end", p)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"EMPTY_TIMEOUT\"}")
                .exchange())
        .hasStatusOk();
    JsonNode ended = json(get(U1, p));

    assertThat(ended.get("status").asString()).isEqualTo("ENDED");
    assertThat(ended.get("provider").asString()).isEqualTo("TVING");
  }

  @Test
  @DisplayName("FDH-409 케이스 37 — 로비 카드는 방 P TVING, 방 Q NETFLIX이고 작품 집계·필터는 그대로다")
  void lobbyCards() {
    String p = roomP();
    String q = roomQ();

    JsonNode lobby = json(mvc.get().uri("/v1/visitors/rooms").exchange());
    JsonNode filtered =
        json(mvc.get().uri("/v1/visitors/rooms").param("cowatchTitleId", "17").exchange());

    assertThat(card(lobby, p).get("provider").asString()).isEqualTo("TVING");
    assertThat(card(lobby, q).get("provider").asString()).isEqualTo("NETFLIX");
    assertThat(lobby.get("facets").get("animes"))
        .singleElement()
        .satisfies(anime -> assertThat(anime.get("roomCount").asLong()).isEqualTo(2));
    assertThat(filtered.get("items")).hasSize(2);
  }

  @Test
  @DisplayName("FDH-409 케이스 40(방) — 방 P 뒤 Redis를 비우고 단건 조회하면 되살린 방 상태 hash·요약·응답이 방 행의 TVING이다")
  void restoresProviderFromRow() {
    String p = roomP();
    flushRedis();

    JsonNode restored = json(get(U1, p));

    assertThat(restored.get("provider").asString()).isEqualTo("TVING");
    assertThat(redis.opsForHash().get(info(p), "provider")).isEqualTo("TVING");
    assertThat(summaryJson(p).get("provider").asString()).isEqualTo("TVING");
  }

  @Test
  @DisplayName("FDH-409 — 내 참여 목록의 방 스냅샷에도 방 OTT가 실린다")
  void participationsCarryProvider() {
    String p = roomP();

    JsonNode items = json(participations(U1)).get("items");

    assertThat(items)
        .filteredOn(item -> p.equals(item.get("roomId").asString()))
        .singleElement()
        .satisfies(room -> assertThat(room.get("provider").asString()).isEqualTo("TVING"));
  }

  @Test
  @DisplayName(
      "#66 — 쿠팡플레이로 연 방은 200, 응답·방 행·방 상태 hash·로비 요약·생성 사건 스냅샷이 COUPANG_PLAY이고, Redis를 비운 뒤 되살려도"
          + " 방 행의 COUPANG_PLAY다")
  void createsCoupangPlayRoom() {
    MvcTestResult result = create(U1, publicBody(17, 4127, 4130, "\"COUPANG_PLAY\""));

    assertThat(result).hasStatusOk();
    String room = json(result).get("roomId").asString();
    assertThat(json(result).get("provider").asString()).isEqualTo("COUPANG_PLAY");
    assertThat(rowProvider(room)).isEqualTo("COUPANG_PLAY");
    assertThat(redis.opsForHash().get(info(room), "provider")).isEqualTo("COUPANG_PLAY");
    assertThat(summaryJson(room).get("provider").asString()).isEqualTo("COUPANG_PLAY");
    assertThat(events.of(RoomCreated.class))
        .singleElement()
        .satisfies(
            created -> assertThat(created.room().provider()).isEqualTo(OttProvider.COUPANG_PLAY));

    flushRedis();

    assertThat(json(get(U1, room)).get("provider").asString()).isEqualTo("COUPANG_PLAY");
    assertThat(redis.opsForHash().get(info(room), "provider")).isEqualTo("COUPANG_PLAY");
  }

  @Test
  @DisplayName("#66 — 쿠팡플레이 링크가 없는 A2를 COUPANG_PLAY로 열면 422 episode-range-invalid이고 방 행이 없다")
  void rejectsTitleWithoutCoupangPlay() {
    MvcTestResult result = create(U1, publicBody(23, 2301, 2303, "\"COUPANG_PLAY\""));

    assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_ENTITY);
    assertThat(problemType(result)).isEqualTo("episode-range-invalid");
    assertThat(
            jdbc.sql("SELECT count(*) FROM room WHERE status = 'LIVE'").query(Long.class).single())
        .isZero();
  }

  /** 로비 응답에서 그 방의 카드. */
  private static JsonNode card(JsonNode lobby, String roomId) {
    for (JsonNode item : lobby.get("items")) {
      if (roomId.equals(item.get("roomId").asString())) {
        return item;
      }
    }
    throw new AssertionError("로비에 " + roomId + " 없음");
  }
}
