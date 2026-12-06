package com.yris.cowatch.sync.service;

import com.yris.cowatch.common.syncstate.SyncState;
import com.yris.cowatch.common.syncstate.SyncStateProvider;
import com.yris.cowatch.sync.repository.SyncReadResult;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import com.yris.cowatch.sync.repository.SyncScriptCode;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * 방 스냅샷의 동기화 상태 — 읽기 스크립트 한 번의 결과이고 공유 타입 여섯 칸이다(SD-17). 읽기만 하고 아무 키도 만들거나 바꾸지 않는다.
 *
 * <p>동기화 상태만 본다 — 있으면 돌려주고 없으면 빈 값이다(SD-19). 방 도메인의 방 상태와 열린 방인지는 보지 않는다. 끝난 방의 스냅샷 {@code sync}를
 * null로 두는 것은 방 도메인이고, 방 복구는 방 상태를 쓰기 전에 이것을 불러 남은 동기화 상태의 회차를 받는다. 방 찾기·복구·로비 투영이 이것을 부르므로 여기서
 * 초기화하면 서로를 끝없이 부른다 — 상태가 비어 있으면 확장이 동기화 조회를 부른다. Redis 오류는 그대로 던진다(방 스냅샷의 5xx).
 *
 * <p>{@code stub} 밖 프로파일의 빈이다. {@code stub}은 방 도메인의 고정 구현({@code
 * common.stub.FixedSyncStateProvider})을 쓴다(SD-18).
 */
@Service
@Profile("!stub")
public class RedisSyncStateProvider implements SyncStateProvider {

  private final SyncRedisRepository repository;
  private final JsonMapper json;
  private final SyncProperties properties;

  public RedisSyncStateProvider(
      SyncRedisRepository repository, JsonMapper json, SyncProperties properties) {
    this.repository = repository;
    this.json = json;
    this.properties = properties;
  }

  @Override
  public Optional<SyncState> current(String roomId) {
    SyncReadResult read = repository.read(roomId);
    if (read.code() != SyncScriptCode.OK) {
      return Optional.empty();
    }
    StoredSyncState state = StoredSyncState.parse(read.state(), json, properties.interval());
    return Optional.of(
        SyncWireState.of(state, read.nowMs(), null, properties.hostGrace().toMillis())
            .toSyncState());
  }
}
