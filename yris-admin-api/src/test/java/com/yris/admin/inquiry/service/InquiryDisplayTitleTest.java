package com.yris.admin.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 한 줄 제목 규칙 — 접수 서버(core-api)의 알림 요약과 <strong>같은 입력에 같은 결과</strong>여야 한다.
 *
 * <p>두 레포가 각자 구현하므로 케이스를 양쪽에 같은 모양으로 둔다. 한쪽만 고치면 한 문의가 Slack 알림과 어드민 목록에서 다른 이름으로 불리고, 그 어긋남은 사람이 두
 * 화면을 나란히 볼 때만 드러난다.
 */
class InquiryDisplayTitleTest {

  @Test
  @DisplayName("제목 칸이 있으면 그것을 쓴다")
  void prefersTitle() {
    assertThat(InquiryDisplayTitle.of("제휴 제안드립니다", null, "본문 첫 줄")).isEqualTo("제휴 제안드립니다");
  }

  @Test
  @DisplayName("제목이 없고 작품 추가 요청이면 작품명을 쓴다")
  void fallsBackToRequestedAnimeTitle() {
    assertThat(InquiryDisplayTitle.of(null, "원피스", null)).isEqualTo("원피스");
  }

  @Test
  @DisplayName("둘 다 없으면 내용의 첫 비어 있지 않은 줄을 쓴다")
  void fallsBackToFirstContentLine() {
    assertThat(InquiryDisplayTitle.of(null, null, "\n\n  5화 타임라인이 이상해요\n다음 줄"))
        .isEqualTo("5화 타임라인이 이상해요");
  }

  @Test
  @DisplayName("80자를 넘으면 80자에서 자르고 말줄임표를 붙인다")
  void truncatesBeyondLimit() {
    String line = "가".repeat(81);

    String title = InquiryDisplayTitle.of(null, null, line);

    assertThat(title).hasSize(81).startsWith("가".repeat(80)).endsWith("…");
  }

  @Test
  @DisplayName("쓸 값이 하나도 없으면 빈 문자열이다")
  void returnsEmptyWhenNothingToShow() {
    assertThat(InquiryDisplayTitle.of(null, null, null)).isEmpty();
  }
}
