package com.yris.core.users.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 판정 확률·기준값을 점수 표의 칸 값으로 바꾸는 규칙 — 점수는 버리고, 기준값은 자릿수만 맞춘다. */
class NicknameAiReviewTest {

  @Nested
  @DisplayName("점수 칸")
  class Score {

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({"0.12, 0.1200", "0.0, 0.0000", "1.0, 1.0000", "0.123456, 0.1234", "1.0E-5, 0.0000"})
    @DisplayName("소수 넷째 자리까지 남긴다")
    void keepsFourDecimals(double probability, String expected) {
      assertThat(NicknameAiReview.scoreOf(probability)).isEqualTo(new BigDecimal(expected));
    }

    @Test
    @DisplayName("반올림하지 않고 버린다 — 기준값 바로 아래로 통과한 확률이 기준값으로 올라가지 않는다")
    void truncatesSoPassedScoreStaysBelowThreshold() {
      BigDecimal score = NicknameAiReview.scoreOf(0.69996);

      assertThat(score).isEqualTo(new BigDecimal("0.6999"));
      assertThat(score).isLessThan(NicknameAiReview.thresholdOf(0.7));
    }
  }

  @Nested
  @DisplayName("기준값 칸")
  class Threshold {

    @ParameterizedTest(name = "[{index}] {0} → {1}")
    @CsvSource({"0.7, 0.700", "0.725, 0.725", "1.0, 1.000", "0.0, 0.000"})
    @DisplayName("소수 셋째 자리로 맞춘다")
    void scalesToThreeDecimals(double threshold, String expected) {
      assertThat(NicknameAiReview.thresholdOf(threshold)).isEqualTo(new BigDecimal(expected));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(doubles = {0.7005, 0.0001})
    @DisplayName("더 잘게 적힌 값은 반올림하지 않고 터진다 — 설정 검증이 기동에서 먼저 막는다")
    void refusesToRoundFinerThreshold(double threshold) {
      assertThatThrownBy(() -> NicknameAiReview.thresholdOf(threshold))
          .isInstanceOf(ArithmeticException.class);
    }
  }
}
