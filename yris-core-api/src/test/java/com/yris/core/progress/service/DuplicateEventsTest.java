package com.yris.core.progress.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 동일 이벤트 중복 삽입의 흡수 규칙 (§6 D-9 · 케이스 19·30).
 *
 * <p>구 {@code UpsertRetry}를 대체한다: append-only에서 유니크 위반은 실패가 아니라 "이미 반영된 이벤트"라, 단건 쓰기는 <b>무시</b>가 기본
 * 처리이고 재시도는 병합의 경합에만 남는다.
 */
class DuplicateEventsTest {

  @Nested
  @DisplayName("단건 쓰기 — 무시")
  class Ignoring {

    @Test
    @DisplayName("유니크 위반은 삼키고 성공으로 끝낸다")
    void swallowsDuplicate() {
      assertThatCode(
              () ->
                  DuplicateEvents.ignoring(
                      () -> {
                        throw new DataIntegrityViolationException("동일 이벤트");
                      }))
          .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("다시 시도하지 않는다")
    void doesNotRetry() {
      AtomicInteger attempts = new AtomicInteger();

      DuplicateEvents.ignoring(
          () -> {
            attempts.incrementAndGet();
            throw new DataIntegrityViolationException("동일 이벤트");
          });

      // 같은 이벤트를 다시 넣어 봐야 같은 제약에 또 걸린다 — 재시도는 지연만 만든다.
      assertThat(attempts).hasValue(1);
    }

    @Test
    @DisplayName("무결성 위반이 아닌 예외는 그대로 올린다")
    void propagatesOtherFailures() {
      assertThatThrownBy(
              () ->
                  DuplicateEvents.ignoring(
                      () -> {
                        throw new IllegalStateException("DB 장애");
                      }))
          .isInstanceOf(IllegalStateException.class);
    }
  }

  @Nested
  @DisplayName("병합 — 한 번 재시도")
  class RetryingOnce {

    @Test
    @DisplayName("경합으로 진 첫 시도를 한 번 다시 돌린다")
    void retriesLostRace() {
      AtomicInteger attempts = new AtomicInteger();

      // 두 번째 시도에서는 병합의 사전 중복 조회가 그 이벤트를 잡아 통과한다.
      String merged =
          DuplicateEvents.retryingOnce(
              () -> {
                if (attempts.incrementAndGet() == 1) {
                  throw new DataIntegrityViolationException("경합");
                }
                return "병합 결과";
              });

      assertThat(merged).isEqualTo("병합 결과");
      assertThat(attempts).hasValue(2);
    }

    @Test
    @DisplayName("두 번째도 실패하면 경합이 아니라고 보고 그대로 올린다")
    void propagatesSecondFailure() {
      AtomicInteger attempts = new AtomicInteger();

      assertThatThrownBy(
              () ->
                  DuplicateEvents.retryingOnce(
                      () -> {
                        attempts.incrementAndGet();
                        throw new DataIntegrityViolationException("경합 아님");
                      }))
          .isInstanceOf(DataIntegrityViolationException.class);
      assertThat(attempts).hasValue(2);
    }

    @Test
    @DisplayName("성공하면 한 번만 돌린다")
    void runsOnceWhenSucceeding() {
      AtomicInteger attempts = new AtomicInteger();

      DuplicateEvents.retryingOnce(() -> attempts.incrementAndGet());

      assertThat(attempts).hasValue(1);
    }
  }
}
