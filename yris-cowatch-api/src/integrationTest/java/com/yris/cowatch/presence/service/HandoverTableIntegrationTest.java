package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.presence.repository.HostHandoverRepository;
import com.yris.cowatch.room.controller.external.RoomStubController;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 방장 위임 기록 테이블 — 열·제약, 방 행과 함께 지워짐, 대체 초기화가 막히지 않음. */
class HandoverTableIntegrationTest extends PresenceIntegrationTestSupport {

  @Autowired JdbcClient jdbc;
  @Autowired HostHandoverRepository handovers;
  @Autowired RoomStubController stub;
  @Autowired RoomLifecycle lifecycle;

  private long handoverRows() {
    return jdbc.sql("SELECT count(*) FROM room_host_handover").query(Long.class).single();
  }

  private void recordHandover() {
    assertThat(handovers.insert(StubFixtures.R1_UID, U1, U2, 1, "GRACE_EXPIRED", clock.instant()))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("열은 이름·타입·NOT NULL이 정한 대로이고 방·방장 버전 UNIQUE와 방 행 FK(ON DELETE CASCADE)가 있다")
  void hasColumnsAndConstraints() {
    List<Map<String, Object>> columns =
        jdbc.sql(
                """
                SELECT column_name, data_type, is_nullable, character_maximum_length
                FROM information_schema.columns WHERE table_name = 'room_host_handover'
                ORDER BY ordinal_position
                """)
            .query()
            .listOfRows();
    assertThat(columns)
        .extracting(
            c -> c.get("column_name") + " " + c.get("data_type") + " " + c.get("is_nullable"))
        .containsExactly(
            "id bigint NO",
            "room_id bigint NO",
            "previous_host_uid uuid NO",
            "new_host_uid uuid NO",
            "host_version bigint NO",
            "reason character varying NO",
            "handed_over_at timestamp with time zone NO");
    assertThat(columns.get(5)).containsEntry("character_maximum_length", 32);
    assertThat(
            jdbc.sql(
                    """
                    SELECT is_identity, identity_generation FROM information_schema.columns
                    WHERE table_name = 'room_host_handover' AND column_name = 'id'
                    """)
                .query()
                .singleRow())
        .containsEntry("is_identity", "YES")
        .containsEntry("identity_generation", "ALWAYS");

    List<Map<String, Object>> constraints =
        jdbc.sql(
                """
                SELECT conname, contype::text AS type, confdeltype::text AS on_delete,
                       pg_get_constraintdef(oid) AS definition
                FROM pg_constraint WHERE conrelid = 'room_host_handover'::regclass
                  AND contype IN ('u', 'f')
                ORDER BY conname
                """)
            .query()
            .listOfRows();
    assertThat(constraints)
        .extracting(c -> c.get("conname") + " " + c.get("type") + " " + c.get("definition"))
        .containsExactly(
            "fk_room_host_handover_room f FOREIGN KEY (room_id) REFERENCES room(id) ON DELETE CASCADE",
            "uk_room_host_handover u UNIQUE (room_id, host_version)");
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM pg_indexes WHERE tablename = 'room_host_handover'"
                        + " AND indexdef LIKE '%host_uid%'")
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  @DisplayName("기록이 있는 방 행을 지우면 그 방의 위임 기록도 함께 지워진다")
  void cascadesWithRoomRow() {
    recordHandover();

    jdbc.sql(
            "DELETE FROM room_participation WHERE room_id = (SELECT id FROM room WHERE room_uid = :u)")
        .param("u", StubFixtures.R1_UID)
        .update();
    jdbc.sql("DELETE FROM room WHERE room_uid = :u").param("u", StubFixtures.R1_UID).update();

    assertThat(handoverRows()).isZero();
  }

  @Test
  @DisplayName("열린 R1에 위임 기록이 있어도 대체 초기화가 성공하고 R1 위임 기록은 남지 않는다")
  void resetsLiveRoomWithHandover() {
    recordHandover();

    stub.reset();

    assertThat(handoverRows()).isZero();
  }

  @Test
  @DisplayName("빈 방으로 끝난 R1에 위임 기록이 있어도 대체 초기화가 성공하고 R1 위임 기록은 남지 않는다")
  void resetsEmptyEndedRoomWithHandover() {
    recordHandover();
    lifecycle.end(StubFixtures.R1, "EMPTY_TIMEOUT");

    stub.reset();

    assertThat(handoverRows()).isZero();
    assertThat(
            jdbc.sql("SELECT status FROM room WHERE room_uid = :u")
                .param("u", StubFixtures.R1_UID)
                .query(String.class)
                .single())
        .isEqualTo("LIVE");
  }
}
