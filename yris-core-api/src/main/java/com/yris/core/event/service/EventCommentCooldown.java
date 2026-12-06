package com.yris.core.event.service;

import com.yris.core.event.exception.EventCommentRateLimitedException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 이벤트 댓글 30초 한도 — 같은 사람(회원은 계정 번호, 비회원은 방문자 번호)이 <b>한 이벤트에</b> 30초에 1개만 쓴다.
 *
 * <p>키 {@code event:comment:cooldown:<이벤트 키>:<member|visitor>:<번호>}를 {@code SET NX EX 30}으로 잡는다.
 * 잡히면 쓰고, 이미 있으면 막는다. 한 명령이라 같은 사람의 쓰기 둘이 동시에 와도 하나만 잡는다. 이벤트 키가 키에 들어가므로 한 이벤트에 쓴 직후 다른 이벤트에는 막히지
 * 않는다. 쿠루미 이벤트 댓글의 한도와도 키가 갈린다.
 *
 * <p>레이트리밋 필터를 쓰지 않는 이유: 그 필터는 본문을 읽기 전에 토큰을 쓰고, 계정 키 규칙은 비회원을 건너뛴다. 이 한도는 <b>검증을 통과한 쓰기만</b> 세고
 * 비회원도 방문자 번호로 센다.
 *
 * <p><b>장애 시 통과</b>시킨다 — 레이트리밋 필터와 같은 판단이다. 이 한도는 도배 완화이지 접근 통제가 아니고, 막으면 Redis 장애가 댓글 전면 중단이 된다.
 */
@Slf4j
@Component
public class EventCommentCooldown {

  static final Duration WINDOW = Duration.ofSeconds(30);
  static final String KEY_PREFIX = "event:comment:cooldown:";

  private final StringRedisTemplate redisTemplate;

  public EventCommentCooldown(StringRedisTemplate redisTemplate) {
    this.redisTemplate = redisTemplate;
  }

  /**
   * 한도를 잡는다.
   *
   * @throws EventCommentRateLimitedException 같은 회원이 같은 이벤트에 30초 안에 이미 썼을 때
   */
  public void acquireForMember(String eventKey, long userId) {
    acquire(eventKey, "member:" + userId);
  }

  /**
   * 한도를 잡는다.
   *
   * @throws EventCommentRateLimitedException 같은 방문자 번호가 같은 이벤트에 30초 안에 이미 썼을 때
   */
  public void acquireForVisitor(String eventKey, UUID visitorId) {
    acquire(eventKey, "visitor:" + visitorId);
  }

  private void acquire(String eventKey, String subject) {
    String key = KEY_PREFIX + eventKey + ":" + subject;
    Boolean acquired;
    try {
      acquired = redisTemplate.opsForValue().setIfAbsent(key, "1", WINDOW);
    } catch (RuntimeException e) {
      log.warn("이벤트 댓글 한도 카운터 접근 실패 — 통과시킨다", e);
      return;
    }
    if (Boolean.FALSE.equals(acquired)) {
      throw new EventCommentRateLimitedException(retryAfterSeconds(key));
    }
  }

  /** 남은 초 — 최소 1초다(0초는 「지금 다시」로 읽힌다). 읽지 못하면 창 길이를 준다. */
  private long retryAfterSeconds(String key) {
    try {
      Long remaining = redisTemplate.getExpire(key, TimeUnit.SECONDS);
      if (remaining != null && remaining > 0) {
        return remaining;
      }
      return remaining != null && remaining == 0 ? 1 : WINDOW.toSeconds();
    } catch (RuntimeException e) {
      return WINDOW.toSeconds();
    }
  }
}
