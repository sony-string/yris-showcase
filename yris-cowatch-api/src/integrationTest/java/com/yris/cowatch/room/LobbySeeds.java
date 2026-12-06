package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.RestoreResult;
import com.yris.cowatch.room.service.RoomRestorer;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 로비 테스트의 방 넣기 — RDS 방 행·방장 참여 행을 넣은 뒤 방 복구({@link RoomRestorer})로 Redis를 쓴다. 요약·필터 집합·작품 집계가 실제
 * 스크립트로 채워진다.
 *
 * <p>생성 API를 부르지 않는 이유: 로비 케이스는 생성 시각·방장·작품을 마음대로 정해야 하는데(유예·정렬·위임), 생성 API는 그 값을 요청자와 지금 시각으로 정한다.
 * 공개방·비번방 모두 같은 길로 넣고, 비번방 행에는 생성 API와 같은 모양의 입장 코드 해시를 넣는다.
 */
final class LobbySeeds {

  /**
   * 비번방 행의 입장 코드 해시 — 생성 API가 쓰는 것과 같은 BCrypt 해시다. 복구가 이 값을 방 상태로 옮기므로 모양이 실제와 같아야 입장 대조까지 맞는다. 코드는
   * 고정 방 R2와 같다.
   */
  static final String JOIN_CODE_HASH = new JoinCodeHasher().hash(StubFixtures.R2_JOIN_CODE);

  private LobbySeeds() {}

  /** 넣을 방. */
  record Seed(
      String title,
      RoomVisibility visibility,
      long cowatchTitleId,
      long startEpisode,
      long endEpisode,
      UUID host,
      Instant createdAt) {

    Seed withTitle(String value) {
      return new Seed(value, visibility, cowatchTitleId, startEpisode, endEpisode, host, createdAt);
    }

    Seed privateRoom() {
      return new Seed(
          title, RoomVisibility.PRIVATE, cowatchTitleId, startEpisode, endEpisode, host, createdAt);
    }

    Seed onA2() {
      return new Seed(
          title,
          visibility,
          StubFixtures.A2,
          StubFixtures.A2_EPISODES.getFirst(),
          StubFixtures.A2_EPISODES.getLast(),
          host,
          createdAt);
    }

    Seed onTitle(long id) {
      return new Seed(title, visibility, id, startEpisode, endEpisode, host, createdAt);
    }

    Seed hostedBy(UUID value) {
      return new Seed(
          title, visibility, cowatchTitleId, startEpisode, endEpisode, value, createdAt);
    }

    Seed createdAt(Instant value) {
      return new Seed(title, visibility, cowatchTitleId, startEpisode, endEpisode, host, value);
    }
  }

  /** A1 공개방, 방장은 새 사용자, 한 시간 전 생성. */
  static Seed a1(String title) {
    return new Seed(
        title,
        RoomVisibility.PUBLIC,
        StubFixtures.A1,
        StubFixtures.A1_EPISODES.getFirst(),
        StubFixtures.A1_EPISODES.getLast(),
        UUID.randomUUID(),
        Instant.now().minusSeconds(3600));
  }

  /** RDS에 열린 방 행과 방장 참여 행을 넣는다(Redis는 건드리지 않는다). */
  static UUID insertRow(JdbcClient jdbc, Seed seed) {
    UUID roomUid = UUID.randomUUID();
    OffsetDateTime created = OffsetDateTime.ofInstant(seed.createdAt(), ZoneOffset.UTC);
    jdbc.sql(
            """
            INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                              end_cowatch_episode_id, join_code_hash, created_by, host_uid,
                              host_version, status, created_at, updated_at)
            VALUES (:uid, :title, :visibility, :titleId, :start, :end, :hash, :host, :host, 0, 'LIVE',
                    :created, :created)
            """)
        .param("uid", roomUid)
        .param("title", seed.title())
        .param("visibility", seed.visibility().name())
        .param("titleId", seed.cowatchTitleId())
        .param("start", seed.startEpisode())
        .param("end", seed.endEpisode())
        .param("hash", seed.visibility() == RoomVisibility.PRIVATE ? JOIN_CODE_HASH : null)
        .param("host", seed.host())
        .param("created", created)
        .update();
    jdbc.sql(
            """
            INSERT INTO room_participation (room_id, user_uid, joined_at)
            SELECT id, :host, :created FROM room WHERE room_uid = :uid
            """)
        .param("host", seed.host())
        .param("created", created)
        .param("uid", roomUid)
        .update();
    return roomUid;
  }

  /** 방을 넣고 Redis까지 쓴다. */
  static String seed(JdbcClient jdbc, RoomRowRepository rows, RoomRestorer restorer, Seed seed) {
    UUID roomUid = insertRow(jdbc, seed);
    RoomRow row = rows.find(roomUid).orElseThrow();
    assertThat(restorer.restore(row, "test")).isEqualTo(RestoreResult.RESTORED);
    return "r_" + roomUid.toString().replace("-", "");
  }
}
