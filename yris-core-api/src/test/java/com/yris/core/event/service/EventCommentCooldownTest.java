package com.yris.core.event.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

import com.yris.core.event.exception.EventCommentRateLimitedException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;

/** 이벤트 댓글 30초 한도의 키 범위(이벤트 × 사람)와 <b>장애 시 통과</b>. */
@ExtendWith(MockitoExtension.class)
class EventCommentCooldownTest {

  private static final UUID VISITOR = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");
  private static final Duration WINDOW = Duration.ofSeconds(30);

  @Mock private StringRedisTemplate redisTemplate;
  @Mock private ValueOperations<String, String> valueOperations;

  @Test
  @DisplayName("키는 이벤트 키와 사람(회원 계정·방문자 번호)으로 갈린다 — 한 이벤트의 한도가 다른 이벤트를 막지 않는다")
  void scopesKeyByEventAndAuthor() {
    given(redisTemplate.opsForValue()).willReturn(valueOperations);
    given(valueOperations.setIfAbsent(anyString(), eq("1"), eq(WINDOW))).willReturn(true);
    EventCommentCooldown cooldown = new EventCommentCooldown(redisTemplate);

    cooldown.acquireForMember("hero-rank", 7L);
    cooldown.acquireForMember("other-event", 7L);
    cooldown.acquireForVisitor("hero-rank", VISITOR);

    verify(valueOperations).setIfAbsent("event:comment:cooldown:hero-rank:member:7", "1", WINDOW);
    verify(valueOperations).setIfAbsent("event:comment:cooldown:other-event:member:7", "1", WINDOW);
    verify(valueOperations)
        .setIfAbsent("event:comment:cooldown:hero-rank:visitor:" + VISITOR, "1", WINDOW);
  }

  @Test
  @DisplayName("이미 잡힌 키면 429 예외이고, 남은 초를 Retry-After 로 싣는다")
  void rejectsWithinWindow() {
    String key = "event:comment:cooldown:hero-rank:visitor:" + VISITOR;
    given(redisTemplate.opsForValue()).willReturn(valueOperations);
    given(valueOperations.setIfAbsent(key, "1", WINDOW)).willReturn(false);
    given(redisTemplate.getExpire(key, TimeUnit.SECONDS)).willReturn(12L);
    EventCommentCooldown cooldown = new EventCommentCooldown(redisTemplate);

    assertThatThrownBy(() -> cooldown.acquireForVisitor("hero-rank", VISITOR))
        .isInstanceOfSatisfying(
            EventCommentRateLimitedException.class,
            e -> assertThat(e.responseHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("12"));
  }

  @Test
  @DisplayName("Redis 가 죽으면 막지 않고 통과시킨다")
  void failsOpen() {
    given(redisTemplate.opsForValue()).willThrow(new QueryTimeoutException("redis down"));
    EventCommentCooldown cooldown = new EventCommentCooldown(redisTemplate);

    assertThatCode(() -> cooldown.acquireForMember("hero-rank", 7L)).doesNotThrowAnyException();
  }
}
