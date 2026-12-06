package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.exception.InvalidRequestException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 방제 형식 — 공백 정리·코드 포인트 길이·제어 문자. */
class RoomTitlesTest {

  private static final int MAX = 50;

  @Test
  @DisplayName("앞뒤 공백을 걷어 돌려준다")
  void strips() {
    assertThat(RoomTitles.normalize("  3기 정주행  ", MAX)).isEqualTo("3기 정주행");
  }

  @Test
  @DisplayName("이모지를 한 글자로 세어 50자까지 받고 51자는 거절한다")
  void countsCodePoints() {
    String fifty = "😀".repeat(25) + "가".repeat(25);

    assertThat(RoomTitles.normalize(fifty, MAX)).isEqualTo(fifty);
    assertThatThrownBy(() -> RoomTitles.normalize(fifty + "나", MAX))
        .isInstanceOf(InvalidRequestException.class);
  }

  @ParameterizedTest(name = "[{0}]")
  @NullSource
  @ValueSource(strings = {"", "   ", "첫 줄\n둘째 줄", "탭\t포함", "줄 구분", "문단 구분"})
  @DisplayName("없음·빈 값·공백뿐·제어 문자·줄/문단 구분자는 거절한다")
  void rejectsInvalid(String raw) {
    assertThatThrownBy(() -> RoomTitles.normalize(raw, MAX))
        .isInstanceOf(InvalidRequestException.class);
  }
}
