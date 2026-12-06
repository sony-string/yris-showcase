package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.presence.PresenceQuery;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.presence.PresenceProbes.Published;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.room.service.RoomQueryService;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 방 스냅샷의 참여자 목록·목록 버전·시청자 수와 접속 조회 — 방 단건 조회 서비스와 접속 조회 포트를 직접 부른다. */
class PresenceSnapshotIntegrationTest extends PresenceIntegrationTestSupport {

  private static final String VIEWERS_ALL = "cowatch:room:lobby:viewers:all";

  @Autowired RoomQueryService rooms;
  @Autowired PresenceQuery query;

  private void published(String roomId, long version, UUID... userIds) {
    for (UUID userId : userIds) {
      redis.opsForSet().add(roomKey(roomId, "published"), userId.toString());
    }
    redis
        .opsForHash()
        .putAll(
            roomKey(roomId, "member-version"),
            Map.of("version", Long.toString(version), "hostVersion", "0"));
  }

  private void connected(String roomId, UUID... userIds) {
    for (UUID userId : userIds) {
      redis.opsForHash().put(roomKey(roomId, "users"), userId.toString(), "1");
    }
  }

  private static Set<UUID> ids(List<RoomMember> members) {
    Set<UUID> ids = new HashSet<>();
    members.forEach(member -> ids.add(member.userId()));
    return ids;
  }

  @Nested
  @DisplayName("참여자 목록")
  class Members {

    @Test
    @DisplayName("참여자 단건은 마지막 발행 집합을 방장 먼저 닉네임과 함께 싣고 그 버전을 주며, 닉네임 해소는 방장까지 합쳐 한 번이다")
    void includesPublishedMembers() {
      published(R1, 5, U1, U2);
      clearInvocations(names);

      RoomSnapshot snapshot = rooms.get(R1, U2);

      assertThat(snapshot.members())
          .containsExactly(
              new RoomMember(U1, "민우", "001233", true), new RoomMember(U2, "영표", "000412", false));
      assertThat(snapshot.memberVersion()).isEqualTo(5L);
      verify(names, times(1)).resolve(any());
    }

    @Test
    @DisplayName("스냅샷 집합에 다음 버전 이벤트의 들어온·나간 사람을 적용하면 그 버전의 발행 집합과 같다")
    void appliesNextEventToSnapshot() {
      published(R1, 5, U1, U2);
      connected(R1, U1, U3);
      RoomSnapshot snapshot = rooms.get(R1, U1);
      assertThat(ids(snapshot.members())).containsExactlyInAnyOrder(U1, U2);

      publisher.processDue(R1, "0");

      ViewerCountPayload event =
          (ViewerCountPayload) events.ofType(ViewerCountPublisher.EVENT_TYPE).getFirst().payload();
      assertThat(event.memberVersion()).isEqualTo(snapshot.memberVersion() + 1);
      Set<UUID> applied = ids(snapshot.members());
      applied.removeAll(event.left());
      applied.addAll(ids(event.joined()));
      assertThat(applied).containsExactlyInAnyOrder(U1, U3);
      assertThat(redis.opsForSet().members(roomKey(R1, "published")))
          .containsExactlyInAnyOrder(U1.toString(), U3.toString());
    }

    @Test
    @DisplayName("목록 버전 키가 없으면 참여자 단건은 빈 목록·버전 0이고 키를 만들지 않는다")
    void startsEmptyWithoutVersion() {
      RoomSnapshot snapshot = rooms.get(R1, U1);

      assertThat(snapshot.members()).isEmpty();
      assertThat(snapshot.memberVersion()).isZero();
      assertThat(redis.hasKey(roomKey(R1, "member-version"))).isFalse();
    }
  }

  @Nested
  @DisplayName("참여자 목록이 없는 조회")
  class WithoutMembers {

    @Test
    @DisplayName("비참여자 단건은 참여자 목록·버전이 null이고 목록을 읽지 않는다")
    void omitsForNonMember() {
      published(R1, 5, U1, U2);

      RoomSnapshot snapshot = rooms.get(R1, U4);

      assertThat(snapshot.members()).isNull();
      assertThat(snapshot.memberVersion()).isNull();
      verify(repository, never()).memberSnapshot(anyString());
    }

    @Test
    @DisplayName("비번방 비참여자 단건은 참여자 목록·버전이 null이고 목록을 읽지 않는다")
    void omitsForPrivateRoomNonMember() {
      RoomSnapshot snapshot = rooms.get(R2, U3);

      assertThat(snapshot.members()).isNull();
      assertThat(snapshot.memberVersion()).isNull();
      verify(repository, never()).memberSnapshot(anyString());
    }

    @Test
    @DisplayName("끝난 방 단건은 참여자 목록·버전이 null이고 목록을 읽지 않는다")
    void omitsForEndedRoom() {
      RoomSnapshot snapshot = rooms.get(R3, U1);

      assertThat(snapshot.members()).isNull();
      assertThat(snapshot.memberVersion()).isNull();
      verify(repository, never()).memberSnapshot(anyString());
    }

    @Test
    @DisplayName("서버 안 방 찾기는 참여자 목록·버전이 null이고 목록을 읽지 않는다")
    void omitsForServerLookup() {
      published(R1, 5, U1, U2);

      RoomSnapshot snapshot = roomAccess.find(R1).orElseThrow();

      assertThat(snapshot.members()).isNull();
      assertThat(snapshot.memberVersion()).isNull();
      verify(repository, never()).memberSnapshot(anyString());
    }
  }

  @Nested
  @DisplayName("시청자 수")
  class ViewerCount {

    @Test
    @DisplayName("열린 방 단건의 시청자 수는 로비 점수(마지막 발행 2)가 아니라 접속 사용자 수 3이다")
    void readsConnectedUsers() {
      connected(R1, U1, U2, U3);
      redis.opsForZSet().add(VIEWERS_ALL, R1, 20_000_042d);

      assertThat(rooms.get(R1, U1).viewerCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("끝난 방 단건의 시청자 수는 0이다")
    void zeroForEndedRoom() {
      assertThat(rooms.get(R3, U1).viewerCount()).isZero();
    }

    @Test
    @DisplayName("끊겼다 다시 구독한 사람은 나감(버전 6)·들어옴(버전 7)으로 발행되고, 그 뒤 단건은 시청자 4·목록에 그 사람·버전 7이다")
    void republishesReturningViewer() {
      doNothing().when(publisher).request(anyString());
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      subscribe("c3", U3, R1);
      subscribe("c4", U4, R1);
      redis.delete(PresenceRedisKeys.TIMERS);
      published(R1, 5, U1, U2, U3, U4);
      doCallRealMethod().when(publisher).request(anyString());

      LocalTables.disconnect(registry, "c2");
      presence.onDisconnected("c2", U2, Set.of(R1));
      assertThat(publisher.awaitIdle(Duration.ofSeconds(5))).isTrue();
      redis.delete(roomKey(R1, "viewer-count-lock"));
      clock.setMillis(T + 3000);
      subscribe("c5", U2, R1);
      assertThat(publisher.awaitIdle(Duration.ofSeconds(5))).isTrue();

      assertThat(events.ofType(ViewerCountPublisher.EVENT_TYPE))
          .extracting(Published::payload)
          .containsExactly(
              new ViewerCountPayload(3, 6, U1, 0, List.of(), List.of(U2), null),
              new ViewerCountPayload(
                  4,
                  7,
                  U1,
                  0,
                  List.of(new RoomMember(U2, "영표", "000412", false)),
                  List.of(),
                  null));
      RoomSnapshot snapshot = rooms.get(R1, U2);
      assertThat(snapshot.viewerCount()).isEqualTo(4);
      assertThat(ids(snapshot.members())).contains(U2);
      assertThat(snapshot.memberVersion()).isEqualTo(7L);
    }
  }

  @Nested
  @DisplayName("접속 조회")
  class Query {

    @Test
    @DisplayName("접속한 사용자 집합·수와 사용자별 접속 여부를 Redis 즉시값으로 준다")
    void answersFromRedis() {
      subscribe("c1", U1, R1);

      assertThat(query.connectedUsers(R1)).containsExactly(U1);
      assertThat(query.viewerCount(R1)).isEqualTo(1);
      assertThat(query.isConnected(R1, U1)).isTrue();
      assertThat(query.isConnected(R1, U2)).isFalse();
    }

    @Test
    @DisplayName("마지막 연결이 끊기면 접속 아님이다")
    void notConnectedAfterLeaving() {
      subscribe("c1", U1, R1);

      release("c1", U1, R1);

      assertThat(query.isConnected(R1, U1)).isFalse();
    }

    @Test
    @DisplayName("방 상태가 지워진 방은 접속 상태를 청소하기 전이어도 빈 집합·0·접속 아님이다")
    void emptyForEndedRoomBeforePurge() {
      subscribe("c1", U1, R1);

      redis.delete(PresenceRedisKeys.roomInfo(R1));

      assertThat(query.connectedUsers(R1)).isEmpty();
      assertThat(query.viewerCount(R1)).isZero();
      assertThat(query.isConnected(R1, U1)).isFalse();
    }
  }
}
