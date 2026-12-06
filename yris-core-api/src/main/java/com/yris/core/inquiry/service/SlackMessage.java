package com.yris.core.inquiry.service;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 접수 알림 한 통 — Slack Block Kit 본문을 만든다.
 *
 * <p>담는 것은 <b>어디를 열어 봐야 하는지</b>까지다: 카테고리·제출자·표시 제목·접수 시각·(신고면) 작품과 목차·유형·어드민 링크. 이메일과 본문 전문은 담지 않는다
 * — 알림 채널은 접근 통제가 문의 화면보다 느슨하고, 한 번 올라간 메시지는 회수되지 않는다.
 *
 * <p>사용자 입력은 Slack 이 마크업으로 읽는 자리에 넣기 전에 이스케이프한다. 헤더는 일반 텍스트 블록이라 그대로 둔다 — 거기서 이스케이프하면 사용자가 쓴 {@code
 * <}가 화면에 {@code &lt;}로 보인다.
 */
final class SlackMessage {

  private static final DateTimeFormatter RECEIVED_AT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm '(KST)'").withZone(ZoneId.of("Asia/Seoul"));

  private static final String MEMBER_LABEL = "회원";
  private static final String VISITOR_LABEL = "비회원";
  private static final String UNTITLED_ANIME = "제목 없음";
  private static final String UNKNOWN_BLOCK = "모르겠음";

  private SlackMessage() {}

  static Map<String, Object> of(
      InquirySubmittedEvent event, String categoryLabel, String adminInquiryUrl) {
    String header = "[%s] %s".formatted(categoryLabel, event.displayTitle());
    return Map.of(
        // 알림 미리보기(잠금 화면·채널 목록)에 뜨는 대체 문구 — 블록을 못 그리는 자리의 유일한 내용이다.
        "text",
        escape(
            "[%s] %s · %s"
                .formatted(
                    categoryLabel, submitterLabel(event.submitterType()), event.displayTitle())),
        "blocks",
        List.of(
            Map.of("type", "header", "text", Map.of("type", "plain_text", "text", header)),
            Map.of("type", "section", "fields", fields(event)),
            Map.of(
                "type",
                "actions",
                "elements",
                List.of(
                    Map.of(
                        "type",
                        "button",
                        "text",
                        Map.of("type", "plain_text", "text", "어드민에서 보기"),
                        "url",
                        adminInquiryUrl)))));
  }

  private static List<Map<String, String>> fields(InquirySubmittedEvent event) {
    List<Map<String, String>> fields = new ArrayList<>();
    fields.add(field("제출자", submitterLabel(event.submitterType())));
    fields.add(field("접수", RECEIVED_AT.format(event.submittedAt())));
    if (event.report() != null) {
      InquirySubmittedEvent.Report report = event.report();
      fields.add(
          field(
              "작품",
              "%s · 시즌 %d · %d화"
                  .formatted(
                      report.animeTitleKo() == null ? UNTITLED_ANIME : report.animeTitleKo(),
                      report.seasonNumber(),
                      report.episodeNumber())));
      fields.add(
          field(
              "목차 · 유형",
              "%s · %s"
                  .formatted(
                      report.blockType() == null ? UNKNOWN_BLOCK : report.blockType(),
                      report.reportType())));
    }
    return fields;
  }

  private static Map<String, String> field(String label, String value) {
    // 줄바꿈은 플랫폼이 아니라 Slack 의 표기다 — %n 을 쓰면 윈도 빌드에서 CRLF 가 실린다.
    return Map.of("type", "mrkdwn", "text", "*%s*\n%s".formatted(label, escape(value)));
  }

  private static String submitterLabel(String submitterType) {
    return "member".equals(submitterType) ? MEMBER_LABEL : VISITOR_LABEL;
  }

  /** Slack 의 마크업 문자 셋 — 순서가 중요하다(앰퍼샌드를 먼저 바꾸지 않으면 뒤에 만든 엔티티가 다시 바뀐다). */
  private static String escape(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
