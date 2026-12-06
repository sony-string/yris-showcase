package com.yris.cowatch.room.repository;

import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 기록 보류 목록 — 재시도를 다 쓴 기록을 두었다가 주기 작업이 RDS에 반영한다. RDS 장애 대비용이며 Redis가 비면 함께 잃는다.
 *
 * <p>반영은 앞에서 지우지 않고 읽은 뒤, RDS 쓰기에 성공한 건만 지운다. 같은 건이 두 번 반영돼도 작성기가 멱등이라 무해하다.
 */
@Repository
public class RecordPendingRepository {

  private final StringRedisTemplate redis;

  public RecordPendingRepository(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /** 목록 끝에 기록 JSON을 넣는다. */
  public void push(String recordJson) {
    redis.opsForList().rightPush(RoomRedisKeys.RECORD_PENDING, recordJson);
  }

  public long length() {
    Long size = redis.opsForList().size(RoomRedisKeys.RECORD_PENDING);
    return size == null ? 0 : size;
  }

  /** 앞에서부터 {@code count}건을 지우지 않고 읽는다. */
  public List<String> peek(long count) {
    if (count <= 0) {
      return List.of();
    }
    List<String> items = redis.opsForList().range(RoomRedisKeys.RECORD_PENDING, 0, count - 1);
    return items == null ? List.of() : items;
  }

  /** 같은 값의 항목 하나를 앞에서부터 찾아 지운다. */
  public void remove(String recordJson) {
    redis.opsForList().remove(RoomRedisKeys.RECORD_PENDING, 1, recordJson);
  }
}
