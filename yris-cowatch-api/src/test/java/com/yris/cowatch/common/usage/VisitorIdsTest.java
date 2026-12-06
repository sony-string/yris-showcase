package com.yris.cowatch.common.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** 방문자 번호 헤더 해석 — 8-4-4-4-12 16진만 받고 소문자로 접는다. */
class VisitorIdsTest {

  private static final String VISITOR = "0f8c2b1e-4a5d-4c3b-9e7f-112233445566";

  @Test
  @DisplayName("소문자 8-4-4-4-12면 같은 UUID다")
  void parsesLowercase() {
    assertThat(VisitorIds.parse(VISITOR)).contains(UUID.fromString(VISITOR));
  }

  @Test
  @DisplayName("대문자 16진은 소문자 UUID로 접는다")
  void foldsUppercase() {
    assertThat(VisitorIds.parse(VISITOR.toUpperCase()))
        .hasValueSatisfying(id -> assertThat(id.toString()).isEqualTo(VISITOR));
  }

  @Test
  @DisplayName("짧은 묶음은 UUID.fromString이 받아 줘도 거부한다")
  void rejectsShortGroups() {
    assertThat(VisitorIds.parse("1-2-3-4-5")).isEmpty();
  }

  @ParameterizedTest(name = "[{0}]")
  @NullAndEmptySource
  @ValueSource(
      strings = {
        " " + VISITOR,
        VISITOR + " ",
        "{" + VISITOR + "}",
        VISITOR + "0",
        "abc",
        "0f8c2b1e4a5d4c3b9e7f112233445566",
        "0f8c2b1e-4a5d-4c3b-9e7f-11223344556g"
      })
  @DisplayName("없음·빈 값·앞뒤 공백·중괄호·37자·하이픈 없음·16진 아님은 빈 값이다")
  void rejectsMalformed(String raw) {
    assertThat(VisitorIds.parse(raw)).isEmpty();
  }
}
