package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.room.dto.interdomain.result.LiveRoomResult;
import com.yris.cowatch.room.dto.interdomain.result.RoomStatusResult;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.room.service.RoomQueryService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 실시간 접속 기능의 대조가 쓰는 RDS 조회 — 열린 방 목록과 ID 목록의 상태. */
class RoomStatusQueryIntegrationTest extends RoomIntegrationTestSupport {

  @Autowired RoomQueryService queries;
  @Autowired RoomLifecycle lifecycle;
  @MockitoSpyBean RoomRowRepository rows;

  @Test
  @DisplayName("열린 방 목록은 LIVE 방만 대외 ID와 생성 시각으로 준다 — 끝난 방은 빠진다")
  void listsLiveRoomsOnly() {
    // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 U3이 만든다.
    String created = createA1Room(U3);
    lifecycle.end(R2, "EMPTY_TIMEOUT");

    List<LiveRoomResult> live = queries.listLiveRooms();

    assertThat(live).extracting(LiveRoomResult::roomId).containsExactlyInAnyOrder(R1, created);
    assertThat(live).allSatisfy(room -> assertThat(room.createdAt()).isNotNull());
  }

  @Test
  @DisplayName("상태 조회는 LIVE·ENDED를 문자열로 주고, 행 없는 ID와 형식이 틀린 ID는 결과에서 뺀다")
  void readsStatusesAndSkipsMissingOrMalformed() {
    String missing = "r_" + "0".repeat(32);

    List<RoomStatusResult> statuses =
        queries.findStatuses(List.of(R1, R3, missing, "junk", "r_ABC", R1));

    assertThat(statuses)
        .containsExactlyInAnyOrder(
            new RoomStatusResult(R1, "LIVE"), new RoomStatusResult(R3, "ENDED"));
  }

  @Test
  @DisplayName("형식이 틀린 ID만 받으면 RDS를 조회하지 않는다")
  void skipsQueryForMalformedOnly() {
    clearInvocations(rows);

    assertThat(queries.findStatuses(List.of("junk", "cowatch:presence:rooms"))).isEmpty();

    verify(rows, times(0)).findEndStates(anyCollection());
  }

  @Test
  @DisplayName("ID가 500개를 넘으면 500개씩 나눠 읽고 결과를 합친다")
  void splitsIntoBatchesOfFiveHundred() {
    List<String> ids = new ArrayList<>();
    for (int i = 0; i < 1_000; i++) {
      ids.add("r_" + UUID.randomUUID().toString().replace("-", ""));
    }
    ids.add(R1);
    ids.add(R3);
    clearInvocations(rows);

    List<RoomStatusResult> statuses = queries.findStatuses(ids);

    @SuppressWarnings("unchecked")
    ArgumentCaptor<Collection<UUID>> batches = ArgumentCaptor.forClass(Collection.class);
    verify(rows, times(3)).findEndStates(batches.capture());
    assertThat(batches.getAllValues()).extracting(Collection::size).containsExactly(500, 500, 2);
    assertThat(statuses)
        .containsExactlyInAnyOrder(
            new RoomStatusResult(R1, "LIVE"), new RoomStatusResult(R3, "ENDED"));
  }
}
