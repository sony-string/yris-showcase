package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.service.LobbyViewerCount;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

class RoomQueryIntegrationTest extends RoomIntegrationTestSupport {

  @MockitoSpyBean RoomRedisRepository roomRedis;
  @MockitoSpyBean CatalogClient catalog;
  @MockitoSpyBean SyncStateProvider syncStates;
  @Autowired RoomLifecycle lifecycle;
  @Autowired LobbyViewerCount viewerCount;

  @Nested
  @DisplayName("단건")
  class Single {

    @Test
    @DisplayName("참여자는 전체 스냅샷과 구독 목적지 셋을 받는다")
    void memberGetsFullSnapshot() {
      JsonNode room = json(get(U1, R1));

      assertThat(room.get("me").get("userId").asString()).isEqualTo(U1.toString());
      assertThat(room.get("subscribe"))
          .extracting(JsonNode::asString)
          .containsExactly(
              "/topic/rooms/" + R1 + "/room",
              "/topic/rooms/" + R1 + "/sync",
              "/topic/rooms/" + R1 + "/chat");
    }

    @Test
    @DisplayName("비참여자는 전체 스냅샷을 받되 me·subscribe가 null이다")
    void outsiderGetsSnapshotWithoutMe() {
      MvcTestResult result = get(U5, R1);

      assertThat(result).hasStatusOk();
      JsonNode room = json(result);
      assertThat(room.get("title").asString()).isEqualTo("진격거 2기 정주행");
      assertThat(room.get("me").isNull()).isTrue();
      assertThat(room.get("subscribe").isNull()).isTrue();
    }

    @Test
    @DisplayName("끝난 방(1시간 전)은 200 ENDED에 종료 시각을 싣고 시청자 0, me·subscribe·sync null이다")
    void endedRoomWithinDay() {
      JsonNode room = json(get(U1, R3));

      assertThat(room.get("status").asString()).isEqualTo("ENDED");
      assertThat(room.get("endedAt").isNull()).isFalse();
      assertThat(room.get("viewerCount").asLong()).isZero();
      assertThat(room.get("me").isNull()).isTrue();
      assertThat(room.get("subscribe").isNull()).isTrue();
      assertThat(room.get("sync").isNull()).isTrue();
    }

    @Test
    @DisplayName("작품 조회가 실패하면 5xx이고 작품 칸을 null로 채운 200을 내지 않는다")
    void failsWhenCatalogFails() {
      doThrow(new DataAccessResourceFailureException("catalog down"))
          .when(catalog)
          .findSupportedTitle(anyLong());

      MvcTestResult result = get(U1, R1);

      assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
    }
  }

  @Nested
  @DisplayName("동기화 상태와 지원 목록에서 빠진 작품")
  class SyncAndCatalog {

    @Test
    @DisplayName("R1은 대체 동기화 상태(5화 일시정지)를 싣고, 새 방은 null이다")
    void carriesSyncState() {
      JsonNode sync = json(get(U1, R1)).get("sync");
      assertThat(sync.get("episode"))
          .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4131,\"season\":2,\"episode\":5}"));
      assertThat(sync.get("playing").asBoolean()).isFalse();
      assertThat(sync.has("guideAvailable")).isFalse();

      // U2는 R2의 방장이라 방을 더 만들지 못한다(방장 방 수 상한 1).
      String fresh = createA1Room(U3);
      assertThat(json(get(U3, fresh)).get("sync").isNull()).isTrue();
    }

    @Test
    @DisplayName("지원 목록에서 빠진 작품의 방은 같이보기 ID만 남기고 작품명·포스터·이은 작품·회차 번호가 null이다")
    void nullsRemovedTitle() {
      doReturn(Optional.empty()).when(catalog).findSupportedTitle(17L);

      JsonNode room = json(get(U1, R1));

      JsonNode anime = room.get("anime");
      assertThat(anime.get("cowatchTitleId").asLong()).isEqualTo(17);
      assertThat(anime.get("animeId").isNull()).isTrue();
      assertThat(anime.get("title").get("ko").isNull()).isTrue();
      assertThat(anime.get("title").get("en").isNull()).isTrue();
      assertThat(anime.get("coverAssetUrl").isNull()).isTrue();
      assertThat(anime.get("bannerAssetUrl").isNull()).isTrue();
      assertThat(room.get("episodeRange").get("start"))
          .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4127,\"season\":null,\"episode\":null}"));
    }
  }

  @Nested
  @DisplayName("내 참여 방")
  class Participations {

    @Test
    @DisplayName("참여한 열린 방을 첫 입장이 늦은 순으로 주고, 없으면 빈 배열이다")
    void listsLatestFirst() {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — U4가 만든다.
      String roomA = createA1Room(U4);
      String roomB = createA1Room(U3);
      join(U2, roomA);
      join(U2, roomB);

      JsonNode items = json(participations(U2)).get("items");

      assertThat(items)
          .extracting(item -> item.get("roomId").asString())
          .containsExactly(roomB, roomA);
      assertThat(json(participations(U5)).get("items")).isEmpty();
    }

    @Test
    @DisplayName("끝난 방은 목록에서 빠진다")
    void dropsEndedRoom() {
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — U4가 만든다.
      String roomA = createA1Room(U4);
      String roomB = createA1Room(U3);
      join(U2, roomA);
      join(U2, roomB);

      lifecycle.end(roomB, "EMPTY_TIMEOUT");

      assertThat(json(participations(U2)).get("items"))
          .extracting(item -> item.get("roomId").asString())
          .containsExactly(roomA);
    }
  }

  @Nested
  @DisplayName("방 단위 복구")
  class Restore {

    @Test
    @DisplayName("Redis를 비운 뒤 단건 조회는 RDS의 참여·강퇴·입장 순서·버전과 요약·집합·집계를 되살린다")
    void restoresFromRows() {
      double before = counter("yris.room.restored", "trigger", "get");
      flushRedis();

      MvcTestResult result = get(U1, R1);

      assertThat(result).hasStatusOk();
      assertThat(redis.opsForSet().members(members(R1)))
          .containsExactlyInAnyOrder(U1.toString(), U2.toString(), U3.toString());
      assertThat(redis.opsForSet().members(kicked(R1))).containsExactly(U4.toString());
      assertThat(redis.opsForZSet().range(joinOrder(R1), 0, -1))
          .containsExactly(U1.toString(), U2.toString(), U3.toString());
      assertThat(redis.opsForHash().get(info(R1), "hostVersion")).isEqualTo("0");
      JsonNode summary =
          JSON.readTree(redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", R1));
      assertThat(summary.get("nowEpisode").get("cowatchEpisodeId").asLong()).isEqualTo(4131);
      assertThat(summary.get("anime").get("coverAssetKey").asString())
          .isEqualTo("cowatch/titles/17/cover.jpg");
      assertThat(summary.get("anime").get("bannerAssetKey").asString())
          .isEqualTo("cowatch/titles/17/banner.jpg");
      for (String scope : List.of("all", "public", "anime:17", "anime:17:public")) {
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:viewers:" + scope, R1)).isNotNull();
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:created:" + scope, R1)).isNotNull();
      }
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-count", "17")).isEqualTo("1");
      assertThat(counter("yris.room.restored", "trigger", "get")).isEqualTo(before + 1);

      // 입장 순서 점수는 RDS의 첫 입장 시각(ms)이다.
      for (var participation :
          jdbc.sql(
                  "SELECT p.user_uid, p.joined_at FROM room_participation p JOIN room r"
                      + " ON r.id = p.room_id WHERE r.room_uid = :uid AND p.kicked_at IS NULL")
              .param("uid", uidOf(R1))
              .query()
              .listOfRows()) {
        assertThat(
                redis.opsForZSet().score(joinOrder(R1), participation.get("user_uid").toString()))
            .isEqualTo((double) ((java.sql.Timestamp) participation.get("joined_at")).getTime());
      }
      // 시청자 수 0인 방의 시청자 점수는 로비 순번의 하위 일곱 자리다.
      long seq = Long.parseLong((String) redis.opsForHash().get(info(R1), "lobbySeq"));
      for (String scope : List.of("all", "public", "anime:17", "anime:17:public")) {
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:viewers:" + scope, R1))
            .isEqualTo((double) (seq % 10_000_000));
      }
    }

    @Test
    @DisplayName("동시 요청 열 건이 모두 RDS를 읽은 뒤 복구 스크립트로 몰려도 전부 200이고 복구는 한 번만 일어난다")
    void restoresOnceUnderConcurrency() throws Exception {
      double before = counter("yris.room.restored", "trigger", "get");
      flushRedis();
      // 열 요청이 모두 RDS를 읽고 복구 스크립트 앞에 닿을 때까지 붙잡았다가 한꺼번에 놓는다.
      CountDownLatch allRead = new CountDownLatch(10);
      doAnswer(
              invocation -> {
                allRead.countDown();
                assertThat(allRead.await(10, TimeUnit.SECONDS)).isTrue();
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .restore(any(), any(), any(), any(), any(), any());
      ExecutorService pool = Executors.newFixedThreadPool(10);
      try {
        Callable<Integer> attempt = () -> get(U1, R1).getResponse().getStatus();
        List<Callable<Integer>> attempts = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
          attempts.add(attempt);
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : pool.invokeAll(attempts)) {
          statuses.add(future.get());
        }

        assertThat(statuses).containsOnly(200);
        verify(roomRedis, times(10)).restore(any(), any(), any(), any(), any(), any());
        assertThat(counter("yris.room.restored", "trigger", "get")).isEqualTo(before + 1);
        assertThat(redis.opsForSet().members(members(R1)))
            .containsExactlyInAnyOrder(U1.toString(), U2.toString(), U3.toString());
      } finally {
        pool.shutdownNow();
      }
    }

    @Test
    @DisplayName("동기화 상태가 없는 방을 되살리면 요약의 지금 회차는 시작 회차다")
    void usesStartEpisodeWithoutSync() {
      doReturn(Optional.empty()).when(syncStates).current(anyString());
      flushRedis();

      get(U1, R1);

      JsonNode summary =
          JSON.readTree(redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", R1));
      assertThat(summary.get("nowEpisode").get("cowatchEpisodeId").asLong()).isEqualTo(4127);
    }

    @Test
    @DisplayName("지원 목록에서 빠진 작품의 방을 되살리면 요약도 그 시점 목록을 따라 작품 칸이 null이고 회차 참조는 같이보기 ID만 있다")
    void restoresRemovedTitleWithNulls() {
      doReturn(Optional.empty()).when(catalog).findSupportedTitle(17L);
      flushRedis();

      get(U1, R1);

      JsonNode summary =
          JSON.readTree(redis.<String, String>opsForHash().get("cowatch:room:lobby:summary", R1));
      JsonNode anime = summary.get("anime");
      assertThat(anime.get("cowatchTitleId").asLong()).isEqualTo(17);
      assertThat(anime.get("animeId").isNull()).isTrue();
      assertThat(anime.get("title").get("ko").isNull()).isTrue();
      assertThat(anime.get("title").get("en").isNull()).isTrue();
      assertThat(anime.get("coverAssetKey").isNull()).isTrue();
      assertThat(anime.get("bannerAssetKey").isNull()).isTrue();
      assertThat(summary.get("nowEpisode"))
          .isEqualTo(JSON.readTree("{\"cowatchEpisodeId\":4131,\"season\":null,\"episode\":null}"));
    }
  }

  @Nested
  @DisplayName("시청자 수 포트")
  class ViewerCountPort {

    @Test
    @DisplayName("네 시청자 집합 점수를 시청자 수로 고치고 생성 집합은 그대로 둔다")
    void updatesViewerSets() {
      get(U1, R1);
      long seq = Long.parseLong((String) redis.opsForHash().get(info(R1), "lobbySeq"));
      Double created = redis.opsForZSet().score("cowatch:room:lobby:created:all", R1);

      viewerCount.update(R1, 3);

      for (String scope : List.of("all", "public", "anime:17", "anime:17:public")) {
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:viewers:" + scope, R1))
            .isEqualTo(3 * 10_000_000d + seq % 10_000_000);
      }
      assertThat(redis.opsForZSet().score("cowatch:room:lobby:created:all", R1)).isEqualTo(created);
    }

    @Test
    @DisplayName("끝난 방은 아무 집합에도 되살리지 않고 성공으로 끝낸다")
    void ignoresEndedRoom() {
      get(U1, R1);
      lifecycle.end(R1, "EMPTY_TIMEOUT");

      viewerCount.update(R1, 2);

      assertThat(redis.keys("cowatch:room:lobby:viewers:*"))
          .allSatisfy(key -> assertThat(redis.opsForZSet().score(key, R1)).isNull());
      verify(roomRedis, times(0)).updateViewers(eq(R1), anyLong(), any(), anyLong());
    }
  }
}
