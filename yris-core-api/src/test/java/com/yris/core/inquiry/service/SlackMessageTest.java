package com.yris.core.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 알림 본문 — 무엇을 싣고 무엇을 싣지 않는가, 그리고 사용자 입력을 어디서 이스케이프하는가.
 *
 * <p>이스케이프 자리를 고정하는 것이 요점이다: Slack 이 마크업으로 읽는 자리(대체 문구·섹션 필드)에는 이스케이프한 값이, 일반 텍스트 블록인 헤더에는 원문이 들어가야
 * 한다. 반대로 하면 헤더에 {@code &lt;}가 그대로 보이거나, 사용자가 쓴 문자가 링크·강조로 해석된다.
 */
class SlackMessageTest {

  private static final Instant SUBMITTED_AT = Instant.parse("2026-09-14T03:03:00Z");

  @Test
  @DisplayName("신고가 아니면 제출자·접수 두 필드만 싣는다")
  void carriesOnlySubmitterAndReceivedAtForPlainInquiry() {
    Map<String, Object> message =
        SlackMessage.of(
            event("member", "제휴 제안드립니다", null), "제휴 문의", "https://admin.example/inquiries/7");

    assertThat(sectionFields(message))
        .extracting(field -> field.get("text"))
        .containsExactly("*제출자*\n회원", "*접수*\n2026-09-14 12:03 (KST)");
    assertThat(message.get("text")).isEqualTo("[제휴 문의] 회원 · 제휴 제안드립니다");
  }

  @Test
  @DisplayName("신고면 작품과 목차·유형을 덧붙인다")
  void addsReportFields() {
    InquirySubmittedEvent.Report report =
        new InquirySubmittedEvent.Report("진격의 거인", 1, 5, "timeline", "spoiler");

    Map<String, Object> message =
        SlackMessage.of(
            event("visitor", "5화 타임라인이 이상해요", report),
            "가이드 오류 신고",
            "https://admin.example/inquiries/7");

    assertThat(sectionFields(message))
        .extracting(field -> field.get("text"))
        .contains("*작품*\n진격의 거인 · 시즌 1 · 5화", "*목차 · 유형*\ntimeline · spoiler");
  }

  @Test
  @DisplayName("작품 제목이 없으면 「제목 없음」, 목차를 안 고르면 「모르겠음」이다")
  void fillsBlanksWithReadableLabels() {
    InquirySubmittedEvent.Report report =
        new InquirySubmittedEvent.Report(null, 2, 3, null, "fact-error");

    Map<String, Object> message =
        SlackMessage.of(
            event("member", "제목", report), "가이드 오류 신고", "https://admin.example/inquiries/7");

    assertThat(sectionFields(message))
        .extracting(field -> field.get("text"))
        .contains("*작품*\n제목 없음 · 시즌 2 · 3화", "*목차 · 유형*\n모르겠음 · fact-error");
  }

  @Test
  @DisplayName("마크업으로 읽히는 자리만 이스케이프하고 헤더는 원문이다")
  void escapesOnlyWhereSlackParsesMarkup() {
    InquirySubmittedEvent.Report report =
        new InquirySubmittedEvent.Report("<b>&</b>", 1, 1, "timeline", "other");

    Map<String, Object> message =
        SlackMessage.of(
            event("member", "<b>&</b>", report), "가이드 오류 신고", "https://admin.example/inquiries/7");

    assertThat(message.get("text")).asString().contains("&lt;b&gt;&amp;&lt;/b&gt;");
    assertThat(sectionFields(message))
        .extracting(field -> field.get("text"))
        .contains("*작품*\n&lt;b&gt;&amp;&lt;/b&gt; · 시즌 1 · 1화");
    assertThat(headerText(message)).isEqualTo("[가이드 오류 신고] <b>&</b>");
  }

  @Test
  @DisplayName("어드민 상세 링크를 버튼으로 싣는다")
  void carriesAdminLinkButton() {
    Map<String, Object> message =
        SlackMessage.of(event("member", "제목", null), "기타", "https://admin.example/inquiries/7");

    Map<?, ?> actions = blocks(message).get(2);
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> elements = (List<Map<String, Object>>) actions.get("elements");
    assertThat(elements.getFirst()).containsEntry("url", "https://admin.example/inquiries/7");
  }

  private static InquirySubmittedEvent event(
      String submitterType, String displayTitle, InquirySubmittedEvent.Report report) {
    return new InquirySubmittedEvent(
        7L, "partnership", submitterType, displayTitle, SUBMITTED_AT, report);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, String>> sectionFields(Map<String, Object> message) {
    return (List<Map<String, String>>) blocks(message).get(1).get("fields");
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> blocks(Map<String, Object> message) {
    return (List<Map<String, Object>>) message.get("blocks");
  }

  private static String headerText(Map<String, Object> message) {
    Map<?, ?> header = (Map<?, ?>) blocks(message).getFirst().get("text");
    return (String) header.get("text");
  }
}
