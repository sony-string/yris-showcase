package com.yris.core.progress.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 병합이 저장할 시각 산출 — {@code created_at = min(로컬 updatedAt, 서버 now)} (케이스 32 · §6 D-4).
 *
 * <p><b>채택 판정 테스트가 없다</b>: 두 축이 누적 이벤트 로그가 되면서 병합이 비교가 아니라 합집합이 됐고, "축별 최신 승"은 저장이 아니라 파생 계층의 성질이
 * 됐다(그쪽은 {@link ReadingHistoryAssemblerTest}가 본다). 여기 남은 규칙은 캡 하나다.
 */
class MergePolicyTest {

  private static final Instant EARLIER = Instant.parse("2026-07-20T00:00:00Z");
  private static final Instant NOW = Instant.parse("2026-07-22T00:00:00Z");

  @Nested
  @DisplayName("저장 시각 산출")
  class Cap {

    @Test
    @DisplayName("서버 시각보다 과거면 로컬 시각을 그대로 저장한다")
    void keepsPastAsIs() {
      // 오래된 항목도 저장에서 빠지지 않는다 — 제외는 곧 유실이다(SC-2).
      assertThat(MergePolicy.cap(EARLIER, NOW)).isEqualTo(EARLIER);
    }

    @Test
    @DisplayName("서버 시각과 같으면 그 시각 그대로다")
    void keepsEqualAsIs() {
      assertThat(MergePolicy.cap(NOW, NOW)).isEqualTo(NOW);
    }

    @Test
    @DisplayName("서버 시각보다 미래면 서버 시각으로 낮춘다")
    void capsFutureToNow() {
      assertThat(MergePolicy.cap(NOW.plusSeconds(1), NOW)).isEqualTo(NOW);
    }

    @Test
    @DisplayName("아주 먼 미래도 서버 시각까지만 내려간다")
    void capsFarFutureToNow() {
      // 미래 값이 저장되면 이후의 정상 갱신을 영구히 이긴다 — 캡이 그 오염을 막는다(ARCH §7).
      assertThat(MergePolicy.cap(NOW.plusSeconds(86_400L * 365), NOW)).isEqualTo(NOW);
    }

    @Test
    @DisplayName("어느 조합에서도 서버 시각을 넘지 않는다")
    void neverExceedsNow() {
      // 조합표의 결론 한 줄 — 산출값은 언제나 min(로컬, now)다.
      assertThat(MergePolicy.cap(EARLIER, NOW)).isBeforeOrEqualTo(NOW);
      assertThat(MergePolicy.cap(NOW, NOW)).isBeforeOrEqualTo(NOW);
      assertThat(MergePolicy.cap(NOW.plusSeconds(1), NOW)).isBeforeOrEqualTo(NOW);
    }
  }
}
