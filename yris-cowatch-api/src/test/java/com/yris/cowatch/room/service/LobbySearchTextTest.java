package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 로비 검색 정규화 — 앞뒤 공백 걷기 → NFC → 소문자 → 공백 제거, 부분 문자열 포함. */
class LobbySearchTextTest {

  private static String nfd(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFD);
  }

  @Nested
  @DisplayName("일치")
  class Matching {

    @Test
    @DisplayName("띄어쓰기가 달라도 일치한다")
    void ignoresSpacing() {
      assertThat(LobbySearchText.contains("진격의 거인 정주행", LobbySearchText.normalize("진격의거인")))
          .isTrue();
    }

    @Test
    @DisplayName("대소문자를 무시한다")
    void ignoresCase() {
      assertThat(LobbySearchText.contains("abc 방", LobbySearchText.normalize("ABC"))).isTrue();
    }

    @Test
    @DisplayName("NFD로 쓴 검색어도 NFC와 같게 일치한다")
    void normalizesQuery() {
      assertThat(LobbySearchText.contains("정주행 달려요", LobbySearchText.normalize(nfd("정주행"))))
          .isTrue();
    }

    @Test
    @DisplayName("NFD로 저장된 방제도 일치한다")
    void normalizesStoredTitle() {
      assertThat(LobbySearchText.contains(nfd("정주행 달려요"), LobbySearchText.normalize("정주행")))
          .isTrue();
    }

    @Test
    @DisplayName("전각 공백·줄 바꿈 없는 공백이 낀 검색어는 공백 없는 것과 같게 일치한다")
    void treatsWideAndNoBreakSpacesAsSpaces() {
      assertThat(LobbySearchText.normalize("진격　의 거인"))
          .isEqualTo(LobbySearchText.normalize("진격의거인"));
    }

    @Test
    @DisplayName("원문이 null이면 일치하지 않는다")
    void nullTextNeverMatches() {
      assertThat(LobbySearchText.contains(null, LobbySearchText.normalize("진격"))).isFalse();
    }
  }

  @Nested
  @DisplayName("빈 값과 길이")
  class Emptiness {

    @Test
    @DisplayName("공백만이면 빈 값이다")
    void blankIsEmpty() {
      assertThat(LobbySearchText.normalize("   \t ")).isEmpty();
    }

    @Test
    @DisplayName("줄 바꿈 없는 공백만 51자여도 빈 값이다")
    void noBreakSpacesAreEmpty() {
      assertThat(LobbySearchText.normalize(" ".repeat(51))).isEmpty();
    }

    @Test
    @DisplayName("길이는 앞뒤를 걷고 NFC로 모은 뒤, 가운데 공백을 빼기 전에 센다")
    void measuresAfterStripAndNfcBeforeSpaceRemoval() {
      assertThat(LobbySearchText.length("  " + "가".repeat(50) + "  ")).isEqualTo(50);
      assertThat(LobbySearchText.length(" " + "가".repeat(50) + " ")).isEqualTo(50);
      assertThat(LobbySearchText.length("가".repeat(20) + " ".repeat(6) + "가".repeat(25)))
          .isEqualTo(51);
      assertThat(LobbySearchText.length(nfd("가".repeat(50)))).isEqualTo(50);
    }

    @Test
    @DisplayName("이모지는 코드 포인트 하나로 센다")
    void countsCodePoints() {
      assertThat(LobbySearchText.length("😀".repeat(50))).isEqualTo(50);
    }
  }
}
