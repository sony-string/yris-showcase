package com.yris.cowatch.common.stub;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import java.time.Instant;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * R1만 동기화 상태가 있는 조회 — {@code stub} 프로파일의 동기화 상태 조회다(계약 9-1). 다른 프로파일은 실제 구현({@code
 * sync.service.RedisSyncStateProvider}) 하나다. R1은 A1 5화에서 일시정지해 있고, 그 밖의 방은 상태가 없다.
 */
@Component
@Profile("stub")
public class FixedSyncStateProvider implements SyncStateProvider {

  static final int R1_EPISODE_NUMBER = 5;

  private static final SyncState R1_STATE = r1State();

  @Override
  public Optional<SyncState> current(String roomId) {
    return StubFixtures.R1.equals(roomId) ? Optional.of(R1_STATE) : Optional.empty();
  }

  private static SyncState r1State() {
    String videoId = FixedCatalogClient.a1NetflixVideoId(R1_EPISODE_NUMBER);
    return new SyncState(
        new EpisodeRef(
            StubFixtures.A1_EPISODES.get(R1_EPISODE_NUMBER - 1),
            StubFixtures.A1_SEASON,
            R1_EPISODE_NUMBER),
        false,
        734_120,
        Instant.parse("2026-09-19T12:00:00.120Z"),
        1,
        new OttRef("NETFLIX", videoId, "https://www.netflix.com/watch/" + videoId, "OK"));
  }
}
