package com.yris.core.users.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.users.exception.NicknameAttemptsExceededException;
import com.yris.core.users.exception.NicknameCheckUnavailableException;
import com.yris.core.users.service.NicknameAttemptLimitSettings.Limit;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 거절 시도 한도의 판정 — 한도 이상이면 429와 다시 시도할 시각, 횟수 키를 못 읽으면 503, 올리기 실패는 원래 응답, 스위치(SPEC-FDH-327-api §3.3,
 * 케이스 29 등). Lua 자체(값·TTL·PEXPIRE)는 진짜 Redis가 있는 통합 테스트({@code NicknameAiIntegrationTest})가 본다.
 *
 * <p>Redis는 스크립트 실행만 갈아 끼운 템플릿으로 흉내 낸다 — 보낸 스크립트·키·인자를 기록하고 정해 둔 답을 돌려준다.
 */
class NicknameAttemptLimitTest {

  private static final long USER_ID = 42L;
  private static final Instant NOW = Instant.parse("2026-10-22T03:00:00.250Z");
  private static final Limit LIMIT = new Limit(3, 60);

  private final NicknameAttemptLimitSettings settings = mock(NicknameAttemptLimitSettings.class);
  private final ScriptedRedis redis = new ScriptedRedis();
  private final NicknameAttemptLimit limit =
      new NicknameAttemptLimit(
          new NicknameAiProperties(true, "sk-test", null, null, null),
          settings,
          redis,
          Clock.fixed(NOW, ZoneOffset.UTC));

  @Nested
  @DisplayName("3단계 — 한도 보기")
  class Check {

    @Test
    @DisplayName("횟수가 한도 미만이면 통과하고 읽은 한도를 돌려준다 — 키는 회원 번호로, 인자는 창 길이(ms)다")
    void passesBelowLimit() {
      given(settings.current()).willReturn(LIMIT);
      redis.reply(() -> List.of(2L, 1_000L));

      assertThat(limit.check(USER_ID)).isEqualTo(LIMIT);

      ScriptedRedis.Call call = redis.calls().getFirst();
      assertThat(call.script()).isSameAs(NicknameAttemptLimit.READ);
      assertThat(call.keys()).containsExactly("nickname:rejects:42");
      assertThat(call.args()).containsExactly("3600000");
    }

    @Test
    @DisplayName("키가 없으면 횟수 0이라 통과한다")
    void absentKeyIsZero() {
      given(settings.current()).willReturn(LIMIT);
      redis.reply(() -> List.of(0L, -2L));

      assertThat(limit.check(USER_ID)).isEqualTo(LIMIT);
    }

    @Test
    @DisplayName("횟수가 한도 이상이면 429이고 다시 시도할 시각은 지금 + 남은 TTL을 초로 올린 값이다 — INFO 한 줄")
    void rejectsAtLimit() {
      given(settings.current()).willReturn(LIMIT);
      redis.reply(() -> List.of(3L, 1_500L));

      try (CapturedLogs logs = CapturedLogs.of(NicknameAttemptLimit.class)) {
        assertThatThrownBy(() -> limit.check(USER_ID))
            .isInstanceOfSatisfying(
                NicknameAttemptsExceededException.class,
                e -> {
                  // 03:00:00.250 + 1.5초 = 03:00:01.750 → 초로 올려 03:00:02.
                  assertThat(e.nextAttemptAt()).isEqualTo(Instant.parse("2026-10-22T03:00:02Z"));
                  assertThat(e.extensions()).containsEntry("nextAttemptAt", "2026-10-22T03:00:02Z");
                  assertThat(e.getMessage()).isEqualTo("닉네임 저장이 여러 번 거절됐어요. 잠시 후 다시 시도해 주세요.");
                });
        assertThat(logs.infos())
            .singleElement()
            .asString()
            .contains("userId=42", "count=3", "nextAttemptAt=2026-10-22T03:00:02Z");
      }
    }

    @Test
    @DisplayName("횟수 키를 읽지 못하면 503이고 WARN cause=read를 남긴다")
    void readFailureIsUnavailable() {
      given(settings.current()).willReturn(LIMIT);
      redis.reply(
          () -> {
            throw new QueryTimeoutException("redis timeout");
          });

      try (CapturedLogs logs = CapturedLogs.of(NicknameAttemptLimit.class)) {
        assertThatThrownBy(() -> limit.check(USER_ID))
            .isInstanceOf(NicknameCheckUnavailableException.class);
        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("nickname.attempt-limit.failed", "cause=read");
      }
    }

    @Test
    @DisplayName("스크립트 답의 모양이 어긋나도 503이다 — 횟수를 모르면 통과시키지 않는다")
    void malformedReplyIsUnavailable() {
      given(settings.current()).willReturn(LIMIT);
      redis.reply(List::of);

      assertThatThrownBy(() -> limit.check(USER_ID))
          .isInstanceOf(NicknameCheckUnavailableException.class);
    }
  }

  @Nested
  @DisplayName("거절 뒤 +1")
  class Count {

    @Test
    @DisplayName("같은 요청이 읽은 창 길이로 INCR 스크립트를 한 번 부른다")
    void incrementsWithRequestWindow() {
      redis.reply(() -> 1L);

      limit.countRejection(USER_ID, new Limit(3, 30));

      ScriptedRedis.Call call = redis.calls().getFirst();
      assertThat(call.script()).isSameAs(NicknameAttemptLimit.INCREMENT);
      assertThat(call.keys()).containsExactly("nickname:rejects:42");
      assertThat(call.args()).containsExactly("1800000");
      verify(settings, never()).current();
    }

    @Test
    @DisplayName("INCR이 실패해도 예외를 내지 않고 WARN cause=incr만 남긴다 — 원래 거절 응답이 나간다")
    void incrementFailureIsSwallowed() {
      redis.reply(
          () -> {
            throw new QueryTimeoutException("redis timeout");
          });

      try (CapturedLogs logs = CapturedLogs.of(NicknameAttemptLimit.class)) {
        assertThatCode(() -> limit.countRejection(USER_ID, LIMIT)).doesNotThrowAnyException();
        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("nickname.attempt-limit.failed", "cause=incr");
      }
    }

    @Test
    @DisplayName("문자 검사 400의 +1은 한도 설정을 먼저 한 번 읽고 그 창으로 올린다")
    void validationRejectionReadsSettingsFirst() {
      given(settings.current()).willReturn(new Limit(5, 15));
      redis.reply(() -> 1L);

      limit.countRejection(USER_ID);

      assertThat(redis.calls()).hasSize(1);
      assertThat(redis.calls().getFirst().args()).containsExactly("900000");
    }

    @Test
    @DisplayName("스위치가 꺼져 있으면 문자 검사 400을 세지 않는다 — 설정도 횟수도 읽지 않는다")
    void switchOffNeverCounts() {
      NicknameAttemptLimit off =
          new NicknameAttemptLimit(
              NicknameAiProperties.disabled(), settings, redis, Clock.fixed(NOW, ZoneOffset.UTC));

      off.countRejection(USER_ID);

      assertThat(off.enabled()).isFalse();
      assertThat(redis.calls()).isEmpty();
      verify(settings, never()).current();
    }
  }

  @Test
  @DisplayName("다시 시도할 시각 — 초 아래가 없으면 그대로, 있으면 다음 초다")
  void nextAttemptAtRoundsUpToSeconds() {
    Instant whole = Instant.parse("2026-10-22T03:00:00Z");

    assertThat(NicknameAttemptLimit.nextAttemptAt(whole, 60_000))
        .isEqualTo(Instant.parse("2026-10-22T03:01:00Z"));
    assertThat(NicknameAttemptLimit.nextAttemptAt(whole, 60_001))
        .isEqualTo(Instant.parse("2026-10-22T03:01:01Z"));
    assertThat(NicknameAttemptLimit.nextAttemptAt(whole.plusMillis(1), 0))
        .isEqualTo(Instant.parse("2026-10-22T03:00:01Z"));
  }

  /** 스크립트 실행만 갈아 끼운 템플릿 — 연결을 만들지 않는다. */
  private static final class ScriptedRedis extends StringRedisTemplate {

    private final List<Call> calls = new ArrayList<>();
    private Supplier<Object> reply = () -> null;

    void reply(Supplier<Object> next) {
      reply = next;
    }

    List<Call> calls() {
      return calls;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T execute(RedisScript<T> script, List<String> keys, Object... args) {
      calls.add(new Call(script, List.copyOf(keys), List.of(args)));
      return (T) reply.get();
    }

    record Call(RedisScript<?> script, List<String> keys, List<Object> args) {}
  }
}
