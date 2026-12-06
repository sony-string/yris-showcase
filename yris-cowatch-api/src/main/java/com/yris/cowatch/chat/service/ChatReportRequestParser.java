package com.yris.cowatch.chat.service;

import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 신고 요청의 형식 검사 — 경로의 messageId와 본문 {@code {reason, reasonText}}.
 *
 * <p>본문을 문자열로 받아 여기서 읽는다. Spring이 JSON으로 바꾸게 두면 변환 실패가 400으로 나가는데, 신고는 형식 위반도 200으로 답해야 한다. roomId
 * 형식은 보지 않는다 — 틀린 roomId는 방 참여 확인에서 {@code room-not-found}로 걸린다.
 */
public final class ChatReportRequestParser {

  private static final Pattern MESSAGE_ID = Pattern.compile("m_[0-9a-f]{32}");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private ChatReportRequestParser() {}

  /**
   * 요청을 읽는다. 모르는 필드는 무시하고, 기타가 아닌 사유의 직접 입력은 버린다.
   *
   * @param messageId 경로의 messageId
   * @param body 요청 본문 그대로 — 없으면 null
   * @return 형식을 지킨 요청. 어기면 비어 있다 — 어느 필드가 틀렸는지는 운영에 쓸 데가 없어 나누지 않는다
   */
  public static Optional<Parsed> parse(String messageId, String body) {
    if (messageId == null
        || !MESSAGE_ID.matcher(messageId).matches()
        || body == null
        || body.isBlank()) {
      return Optional.empty();
    }
    JsonNode root;
    try {
      root = JSON.readTree(body);
    } catch (JacksonException e) {
      return Optional.empty();
    }
    if (root == null || !root.isObject()) {
      return Optional.empty();
    }
    ReportReason reason = reasonOf(root.get("reason"));
    if (reason == null) {
      return Optional.empty();
    }
    if (reason != ReportReason.OTHER) {
      return Optional.of(new Parsed(reason, null));
    }
    JsonNode text = root.get("reasonText");
    if (text == null || !text.isString()) {
      return Optional.empty();
    }
    try {
      // 채팅 본문과 같은 규칙 — 금지 문자 제거 → NFC → 공백 합치기 → 빈 판정 → 200 코드포인트.
      return Optional.of(new Parsed(reason, ChatTextNormalizer.normalize(text.asString())));
    } catch (ChatException e) {
      return Optional.empty();
    }
  }

  private static ReportReason reasonOf(JsonNode node) {
    if (node == null || !node.isString()) {
      return null;
    }
    for (ReportReason reason : ReportReason.values()) {
      if (reason.name().equals(node.asString())) {
        return reason;
      }
    }
    return null;
  }

  /**
   * 형식을 지킨 요청.
   *
   * @param reason 사유
   * @param reasonText 정규화한 직접 입력 사유 — 기타가 아니면 null
   */
  public record Parsed(ReportReason reason, String reasonText) {}
}
