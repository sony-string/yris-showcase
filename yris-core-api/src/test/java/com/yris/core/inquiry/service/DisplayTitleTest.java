package com.yris.core.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 한 줄 제목의 선택 순서와 자르는 규칙 — 어드민 목록과 알림이 같은 값을 보여야 한다. */
class DisplayTitleTest {

  @Nested
  @DisplayName("무엇을 제목으로 쓰는가")
  class Source {

    @Test
    @DisplayName("제목 칸이 있으면 그것을 쓴다")
    void prefersTitle() {
      assertThat(DisplayTitle.of("제휴 제안드립니다", null, "본문 첫 줄")).isEqualTo("제휴 제안드립니다");
    }

    @Test
    @DisplayName("제목이 없고 작품 추가 요청이면 작품명을 쓴다")
    void fallsBackToRequestedAnimeTitle() {
      assertThat(DisplayTitle.of(null, "원피스", null)).isEqualTo("원피스");
    }

    @Test
    @DisplayName("둘 다 없으면 내용의 첫 비어 있지 않은 줄을 쓴다")
    void fallsBackToFirstContentLine() {
      assertThat(DisplayTitle.of(null, null, "\n\n  5화 타임라인이 이상해요\n다음 줄"))
          .isEqualTo("5화 타임라인이 이상해요");
    }

    @Test
    @DisplayName("쓸 값이 하나도 없으면 빈 문자열이다")
    void returnsEmptyWhenNothingToShow() {
      assertThat(DisplayTitle.of(null, null, null)).isEmpty();
    }
  }

  @Nested
  @DisplayName("길이")
  class Length {

    @Test
    @DisplayName("80자를 넘으면 80자에서 자르고 말줄임표를 붙인다")
    void truncatesBeyondLimit() {
      String line = "가".repeat(81);

      String title = DisplayTitle.of(null, null, line);

      assertThat(title).hasSize(81).startsWith("가".repeat(80)).endsWith("…");
    }

    @Test
    @DisplayName("80자면 그대로 둔다")
    void keepsExactLimit() {
      String line = "가".repeat(80);

      assertThat(DisplayTitle.of(null, null, line)).isEqualTo(line);
    }
  }
}
