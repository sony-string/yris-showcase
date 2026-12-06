package com.yris.admin.review.service;

import com.yris.admin.review.exception.ReviewException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록의 커서 — 앞 쪽 마지막 대상의 정렬 자리를 base64url JSON 한 덩어리로 싸 둔다.
 *
 * <p>화면은 커서를 읽지 않고 그대로 되돌려 보낸다. 형식 판본({@code v})을 싣는 것은 정렬 축이 바뀌면 옛 커서를 시끄럽게 거절하기 위해서다 — 조용히 다른
 * 자리에서 이어 받으면 대상이 빠지거나 겹친다.
 */
final class FactCursor {

  private static final int VERSION = 1;

  private FactCursor() {}

  /** 싼다. */
  static String encode(ObjectMapper objectMapper, FactSubjectOrder position) {
    Map<String, Object> cursor = new LinkedHashMap<>();
    cursor.put("v", VERSION);
    cursor.put("r", position.riskTier());
    cursor.put("e", position.firstEpisode());
    cursor.put("bk", position.block());
    cursor.put("k", position.subjectKey());
    byte[] json = objectMapper.writeValueAsString(cursor).getBytes(StandardCharsets.UTF_8);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(json);
  }

  /**
   * 푼다.
   *
   * @return 생략이면 {@code null} — 첫 쪽이다
   * @throws ReviewException 풀 수 없으면 {@code invalid-query}
   */
  static FactSubjectOrder decode(ObjectMapper objectMapper, String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      byte[] json = Base64.getUrlDecoder().decode(raw.trim());
      JsonNode node = objectMapper.readTree(new String(json, StandardCharsets.UTF_8));
      if (!node.isObject()
          || node.path("v").asInt(-1) != VERSION
          || !node.path("r").isIntegralNumber()
          || !node.path("e").isIntegralNumber()
          || !node.path("bk").isString()
          || !node.path("k").isString()) {
        throw invalid(raw);
      }
      return new FactSubjectOrder(
          node.get("r").intValue(),
          node.get("e").intValue(),
          node.get("bk").stringValue(),
          node.get("k").stringValue());
    } catch (IllegalArgumentException | JacksonException exception) {
      throw invalid(raw);
    }
  }

  private static ReviewException invalid(String raw) {
    return ReviewException.invalidQuery("cursor cannot be decoded: %s".formatted(raw));
  }
}
