package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** 입장 코드 형식 — ASCII 영문 대소문자·숫자 4~20자, 앞뒤 공백을 정리하지 않는다. */
class JoinCodesTest {

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"Ab12", "Abcdefghij1234567890"})
  @DisplayName("영문 대소문자·숫자 4자와 20자는 받는다")
  void acceptsBoundaryLengths(String code) {
    assertThat(JoinCodes.valid(code)).isTrue();
  }

  @ParameterizedTest(name = "[{0}]")
  @NullAndEmptySource
  @ValueSource(strings = {"ab1", "Abcdefghij12345678901", " Abc123", "abc-12", "１２３４", "한글코드"})
  @DisplayName("없음·빈 값·3자·21자·앞 공백·하이픈·전각 숫자·한글은 거부한다")
  void rejectsMalformed(String code) {
    assertThat(JoinCodes.valid(code)).isFalse();
  }
}
