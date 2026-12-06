package com.yris.admin.crossdb.core.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 목록 강조 어휘와 저장 문자열.
 *
 * <p>기대값을 손으로 적는다. 열거를 읽어 와 자기 자신과 대조하면 오타가 양쪽에 함께 들어가 공허하게 통과한다. 원천은 core-api 마이그레이션의 CHECK 값이다.
 */
class AnimeListBadgeTest {

  private final AnimeListBadgeConverter converter = new AnimeListBadgeConverter();

  @Test
  @DisplayName("계약값은 new·update 둘이다")
  void vocabularyMatchesTheContract() {
    assertThat(AnimeListBadge.values())
        .extracting(AnimeListBadge::code)
        .containsExactlyElementsOf(List.of("new", "update"));
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @ValueSource(strings = {"NEW", "Update", "", "none", "new "})
  @DisplayName("어휘 밖 값은 빈 값이다 — 대소문자·공백을 접지 않는다")
  void rejectsUnknownCodes(String raw) {
    assertThat(AnimeListBadge.tryFrom(raw)).isEmpty();
  }

  @Test
  @DisplayName("저장 문자열은 계약값 그대로이고 null은 null로 지난다")
  void convertsToContractStrings() {
    assertThat(converter.convertToDatabaseColumn(AnimeListBadge.NEW)).isEqualTo("new");
    assertThat(converter.convertToDatabaseColumn(AnimeListBadge.UPDATE)).isEqualTo("update");
    assertThat(converter.convertToDatabaseColumn(null)).isNull();
    assertThat(converter.convertToEntityAttribute("new")).isEqualTo(AnimeListBadge.NEW);
    assertThat(converter.convertToEntityAttribute("update")).isEqualTo(AnimeListBadge.UPDATE);
    assertThat(converter.convertToEntityAttribute(null)).isNull();
  }

  @Test
  @DisplayName("어휘 밖 저장값을 읽으면 조용히 넘기지 않고 실패한다")
  void failsLoudlyOnUnknownStoredValue() {
    assertThatThrownBy(() -> converter.convertToEntityAttribute("NEW"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("NEW");
  }
}
