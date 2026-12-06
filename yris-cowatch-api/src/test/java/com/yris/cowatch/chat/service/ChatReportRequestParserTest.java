package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.chat.service.ChatReportRequestParser.Parsed;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class ChatReportRequestParserTest {

  private static final String MESSAGE_ID = "m_0192b3c4d5e67a8b9c0d1e2f3a4b5c6d";

  private static Optional<Parsed> parse(String body) {
    return ChatReportRequestParser.parse(MESSAGE_ID, body);
  }

  private static String other(String reasonText) {
    return "{\"reason\":\"OTHER\",\"reasonText\":\"" + reasonText + "\"}";
  }

  @ParameterizedTest(name = "{0}")
  @EnumSource(value = ReportReason.class, names = "OTHER", mode = EnumSource.Mode.EXCLUDE)
  @DisplayName("케이스 1 — 기타가 아닌 사유 코드는 직접 입력 없이 통과한다")
  void acceptsReasonCodes(ReportReason reason) {
    assertThat(parse("{\"reason\":\"" + reason + "\"}")).contains(new Parsed(reason, null));
  }

  @ParameterizedTest(name = "reason = {0}")
  @ValueSource(strings = {"\"abuse\"", "\"HATE\"", "null", "1"})
  @DisplayName("케이스 2 — 모르는 사유·소문자·null·숫자는 위반이다")
  void rejectsUnknownReason(String reason) {
    assertThat(parse("{\"reason\":" + reason + "}")).isEmpty();
  }

  @Test
  @DisplayName("케이스 3 — 직접 입력은 1자·200자 통과, 201자 위반")
  void boundsReasonText() {
    assertThat(parse(other("한"))).contains(new Parsed(ReportReason.OTHER, "한"));
    assertThat(parse(other("가".repeat(200)))).isPresent();
    assertThat(parse(other("가".repeat(201)))).isEmpty();
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "{\"reason\":\"OTHER\"}",
        "{\"reason\":\"OTHER\",\"reasonText\":\"\"}",
        "{\"reason\":\"OTHER\",\"reasonText\":\"  \\n  \"}",
        "{\"reason\":\"OTHER\",\"reasonText\":\"\\u200D\"}",
        "{\"reason\":\"OTHER\",\"reasonText\":1}"
      })
  @DisplayName("케이스 4 — 기타의 직접 입력이 없거나 보이는 글자가 없으면 위반이다")
  void rejectsBlankReasonText(String body) {
    assertThat(parse(body)).isEmpty();
  }

  @Test
  @DisplayName("케이스 5 — 길이는 코드포인트로 센다(이모지 200개 = String.length 400)")
  void countsCodePoints() {
    String emojis = "😀".repeat(200);

    assertThat(emojis).hasSize(400);
    assertThat(parse(other(emojis))).isPresent();
  }

  @Test
  @DisplayName("케이스 6 — 정규화한 값을 돌려준다(NFC·개행 제거·공백 합치기)")
  void normalizesReasonText() {
    String raw = "\u1112\u1161\u11AB\\n    a";

    assertThat(parse(other(raw))).contains(new Parsed(ReportReason.OTHER, "\uD55C a"));
  }

  @Test
  @DisplayName("케이스 7 — 기타가 아닌 사유의 직접 입력은 버린다")
  void dropsReasonTextOfOtherReasons() {
    assertThat(parse("{\"reason\":\"SPOILER\",\"reasonText\":\"abc\",\"extra\":true}"))
        .contains(new Parsed(ReportReason.SPOILER, null));
  }

  @ParameterizedTest(name = "본문 [{0}]")
  @ValueSource(strings = {"hello", "[]", "{}", "", " "})
  @DisplayName("케이스 8 — JSON 객체가 아니거나 비었으면 위반이다")
  void rejectsMalformedBody(String body) {
    assertThat(parse(body)).isEmpty();
  }

  @Test
  @DisplayName("케이스 8 — 본문이 아예 없으면 위반이다")
  void rejectsMissingBody() {
    assertThat(parse(null)).isEmpty();
  }

  @ParameterizedTest(name = "messageId {0}")
  @ValueSource(strings = {"m_XYZ", "R1", "m_0192B3C4D5E67A8B9C0D1E2F3A4B5C6D"})
  @DisplayName("케이스 9 — messageId 형식이 틀리면 위반이다")
  void rejectsMalformedMessageId(String messageId) {
    assertThat(ChatReportRequestParser.parse(messageId, "{\"reason\":\"SPOILER\"}")).isEmpty();
  }
}
