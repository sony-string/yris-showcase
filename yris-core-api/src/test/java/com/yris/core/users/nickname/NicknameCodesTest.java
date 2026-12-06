package com.yris.core.users.nickname;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 식별 코드 발급 — 케이스 15. */
class NicknameCodesTest {

  private static final int SAMPLES = 10_000;

  @Test
  @DisplayName("난수는 0 이상 999,999 이하의 정수다")
  void issuesSixDigitRandomNumber() {
    // 문자가 섞일 자리가 타입에 없다 — 국가 접두를 뺀 뒤로 코드는 숫자 하나다.
    assertThat(IntStream.range(0, SAMPLES).map(index -> NicknameCodes.issue()))
        .allSatisfy(code -> assertThat(code).isBetween(0, 999_999));
  }
}
