package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** 목록 파일 읽기와 항목 종류 판별 — SPEC-FDH-240-cleanbot-api §3.1 목록 파일·항목 종류, 케이스 17·18. */
@ExtendWith(OutputCaptureExtension.class)
class ProfanityWordListTest {

  @Test
  @DisplayName("17 — 주석·빈 줄은 무시하고 앞뒤 공백을 빼며 중복은 하나로, 숫자·기호가 섞인 항목 3개는 버리고 로그에 버린 수를 남긴다")
  void loadsFileDroppingMixedEntries(CapturedOutput output) {
    ProfanityWordList list = ProfanityWordList.load("moderation/fixture/mixed.txt");

    assertThat(list.hangul()).containsExactlyInAnyOrder("시발", "병신");
    assertThat(list.latin()).isEmpty();
    assertThat(list.symbols()).isEmpty();
    assertThat(list.dropped()).isEqualTo(3);
    assertThat(output).contains("moderation/fixture/mixed.txt").contains("dropped=3");
  }

  @Test
  @DisplayName("18 — 예외 항목 8시발은 시발로 쪼그라들지 않고 버려진다")
  void dropsMixedException() {
    ProfanityWordList list = ProfanityWordList.parse(List.of("8시발", "시발점"));

    assertThat(list.hangul()).containsExactly("시발점");
    assertThat(list.dropped()).isEqualTo(1);
  }

  @Test
  @DisplayName("한글 항목은 자모를 합성하고 공백을 뺀다")
  void composesHangulEntries() {
    ProfanityWordList list = ProfanityWordList.parse(List.of("ㅂㅏ보", "ㅅㅂ", "새끼 고양이"));

    assertThat(list.hangul()).containsExactlyInAnyOrder("바보", "ㅅㅂ", "새끼고양이");
  }

  @Test
  @DisplayName("라틴 항목은 소문자·반각으로 바꾸고 단어 사이 공백을 하나로 둔다")
  void preparesLatinEntries() {
    ProfanityWordList list = ProfanityWordList.parse(List.of("FUCK", "ｓｈｉｔ", "son  of a bitch"));

    assertThat(list.latin()).containsExactlyInAnyOrder("fuck", "shit", "son of a bitch");
  }

  @Test
  @DisplayName("한글·라틴·숫자가 하나도 없는 항목은 기호 항목이다")
  void keepsSymbolEntries() {
    ProfanityWordList list = ProfanityWordList.parse(List.of("🖕", "ㅗ"));

    assertThat(list.symbols()).containsExactly("🖕");
    assertThat(list.hangul()).containsExactly("ㅗ");
  }

  @Test
  @DisplayName("한글과 라틴이 섞인 항목은 버린다")
  void dropsHangulLatinMix() {
    ProfanityWordList list = ProfanityWordList.parse(List.of("시val", "tㅂ"));

    assertThat(list.isEmpty()).isTrue();
    assertThat(list.dropped()).isEqualTo(2);
  }

  @Test
  @DisplayName("여러 파일을 읽으면 항목을 합친다")
  void mergesFiles() {
    ProfanityWordList list =
        ProfanityWordList.load("moderation/fixture/mixed.txt", "moderation/fixture/mixed.txt");

    assertThat(list.hangul()).containsExactlyInAnyOrder("시발", "병신");
  }

  @Test
  @DisplayName("파일을 읽지 못하면 실패한다 — 판정 없이 기동하지 않게")
  void failsOnMissingFile() {
    assertThatThrownBy(() -> ProfanityWordList.load("moderation/fixture/none.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("moderation/fixture/none.txt");
  }
}
