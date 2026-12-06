package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ChatTextNormalizerTest {

  private static final String ZWJ = "‍";

  @Nested
  @DisplayName("보이는 글자가 없는 본문")
  class Empty {

    @Test
    @DisplayName("공백·개행·탭만 있으면 chat-empty로 거부한다")
    void rejectsWhitespaceOnly() {
      assertRejected("  \n \t ", ChatErrorCode.EMPTY);
    }

    @Test
    @DisplayName("ZWJ만 있으면 chat-empty로 거부한다")
    void rejectsZwjOnly() {
      assertRejected(ZWJ.repeat(3), ChatErrorCode.EMPTY);
    }
  }

  @Nested
  @DisplayName("길이 판정")
  class Length {

    @Test
    @DisplayName("한글 200자는 그대로 통과한다")
    void accepts200Hangul() {
      String text = "가".repeat(200);

      assertThat(ChatTextNormalizer.normalize(text)).isEqualTo(text);
    }

    @Test
    @DisplayName("한글 201자는 chat-too-long으로 거부한다")
    void rejects201Hangul() {
      assertRejected("가".repeat(201), ChatErrorCode.TOO_LONG);
    }

    @Test
    @DisplayName("합쳐지는 공백은 세지 않고 저장될 텍스트로 센다")
    void countsNormalizedText() {
      String normalized = ChatTextNormalizer.normalize("가".repeat(190) + " ".repeat(20) + "x");

      assertThat(normalized.codePointCount(0, normalized.length())).isEqualTo(192);
    }
  }

  @Nested
  @DisplayName("금지 문자")
  class Forbidden {

    @Test
    @DisplayName("제로폭 공백을 지우고 꺾쇠는 그대로 둔다")
    void removesZeroWidthSpaceKeepsBrackets() {
      assertThat(ChatTextNormalizer.normalize("a​b<b>")).isEqualTo("ab<b>");
    }

    @Test
    @DisplayName("개행은 공백 없이 지우고 연속 공백은 하나로 합친다")
    void removesNewlineCollapsesSpaces() {
      assertThat(ChatTextNormalizer.normalize("안녕\n반가워    요")).isEqualTo("안녕반가워 요");
    }

    @Test
    @DisplayName("양방향 제어 문자를 지운다")
    void removesBidiControl() {
      assertThat(ChatTextNormalizer.normalize("abc‮def")).isEqualTo("abcdef");
    }
  }

  @Nested
  @DisplayName("유니코드 정규화")
  class Unicode {

    @Test
    @DisplayName("분해형 한글을 한 글자로 합친다")
    void composesDecomposedHangul() {
      assertThat(ChatTextNormalizer.normalize("한")).isEqualTo("한");
    }

    @Test
    @DisplayName("결합 이모지의 ZWJ를 보존하고 코드포인트 5개로 센다")
    void keepsZwjSequence() {
      String family = "👨" + ZWJ + "👩" + ZWJ + "👧";

      String normalized = ChatTextNormalizer.normalize(family);

      assertThat(normalized).isEqualTo(family);
      assertThat(normalized.codePointCount(0, normalized.length())).isEqualTo(5);
    }

    @Test
    @DisplayName("전각 공백·줄바꿈 없는 공백도 공백 하나로 합친다")
    void collapsesWideSpaces() {
      assertThat(ChatTextNormalizer.normalize("a　 b")).isEqualTo("a b");
    }
  }

  private static void assertRejected(String raw, ChatErrorCode expected) {
    assertThatThrownBy(() -> ChatTextNormalizer.normalize(raw))
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).errorCode())
        .isEqualTo(expected);
  }
}
