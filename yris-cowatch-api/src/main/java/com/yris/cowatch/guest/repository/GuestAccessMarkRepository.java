package com.yris.cowatch.guest.repository;

import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 비회원 접속 표지 — 같은 접속(비회원·종류·방·IP)이 창 안에 되풀이되면 처음 한 번만 기록하게 한다.
 *
 * <p>입장·연결에는 빈도 제한이 없어, 토큰 하나로 입장·연결을 되풀이하면 접속 기록이 끝없이 는다. 표지는 창 길이의 수명을 단 키 하나다.
 */
@Repository
public class GuestAccessMarkRepository {

  static final String KEY_PREFIX = "cowatch:guest-access:";

  private final StringRedisTemplate redis;

  public GuestAccessMarkRepository(StringRedisTemplate redis) {
    this.redis = redis;
  }

  /**
   * 표지를 건다.
   *
   * @return 창 안에서 처음이면 true — 이미 표지가 있으면 false
   */
  public boolean markFirst(
      UUID guestId, String kind, String roomId, String clientIp, Duration window) {
    return Boolean.TRUE.equals(
        redis.opsForValue().setIfAbsent(key(guestId, kind, roomId, clientIp), "1", window));
  }

  /** 표지를 지운다 — 기록을 쓰지 못했을 때 다음 같은 접속이 다시 쓰게 한다. */
  public void clear(UUID guestId, String kind, String roomId, String clientIp) {
    redis.delete(key(guestId, kind, roomId, clientIp));
  }

  private static String key(UUID guestId, String kind, String roomId, String clientIp) {
    return KEY_PREFIX
        + guestId
        + ':'
        + kind
        + ':'
        + (roomId == null ? "-" : roomId)
        + ':'
        + (clientIp == null ? "-" : clientIp);
  }
}
