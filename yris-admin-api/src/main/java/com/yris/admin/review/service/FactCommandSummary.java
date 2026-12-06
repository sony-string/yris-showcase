package com.yris.admin.review.service;

import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록이 적재하는 명령의 사유 머리말 — 무엇을 어떻게 바꾸는지를 사람이 쓴 사유 앞에 적는다.
 *
 * <p>교정값에는 지금 값도 화면의 문맥(대상 이름·블록 이름)도 남지 않는다. 명령 이력을 나중에 사람이든 도구든 읽을 때 무엇을 했는지 바로 알도록 단위·회차·대상·항목·
 * 바뀌는 값을 적는다. 블록 뷰 값 교정의 머리말과 같은 꼴이되 출처를 «사실 목록»으로 밝힌다. 긴 서술 값이 사유를 덮지 않게 값마다 자른다.
 */
final class FactCommandSummary {

  /** 머리말에 싣는 값 하나의 상한. */
  static final int VALUE_MAX_LENGTH = 80;

  private static final String ORIGIN = "사실 목록";
  private static final String SEPARATOR = " · ";
  private static final String NO_REASON = "(없음)";

  private FactCommandSummary() {}

  /**
   * 고치기.
   *
   * @param current 바뀌는 필드의 지금 값 — 없으면 그 필드는 «(없음)»
   * @param next 바뀌는 필드의 새 값
   */
  static String correction(
      ObjectMapper objectMapper,
      Subject subject,
      String path,
      Map<String, JsonNode> current,
      Map<String, JsonNode> next,
      int replaced,
      String reason) {
    StringBuilder header = head("원천 사실 고치기", subject, true).append(itemPart(path));
    next.forEach(
        (field, value) ->
            header
                .append(SEPARATOR)
                .append(field)
                .append(": ")
                .append(
                    current.get(field) == null ? NO_REASON : clip(objectMapper, current.get(field)))
                .append(" → ")
                .append(clip(objectMapper, value)));
    return tail(header, replaced, reason);
  }

  /** 항목 삭제. */
  static String itemRemoval(Subject subject, String path, int replaced, String reason) {
    return tail(head("항목 삭제", subject, true).append(itemPart(path)), replaced, reason);
  }

  /** 회차 사실 삭제. */
  static String factRemoval(Subject subject, int replaced, String reason) {
    return tail(head("회차 사실 삭제", subject, true), replaced, reason);
  }

  /** 대상 전체 삭제 — 블록 뷰의 카드 삭제와 같은 명령이라 같은 이름을 쓰고, 닿는 회차 상한을 적는다. */
  static String subjectRemoval(Subject subject, int boundary, int replaced, String reason) {
    StringBuilder header =
        head("카드 삭제", subject, false).append(SEPARATOR).append("대상 경계 %d화까지".formatted(boundary));
    return tail(header, replaced, reason);
  }

  /**
   * 머리말의 대상 재료.
   *
   * @param episode 사실의 회차
   * @param blockName 블록의 한국어 표기
   * @param foldKey 저장 키
   * @param label 대상 이름 — 없거나 키와 같으면 싣지 않는다
   */
  record Subject(int episode, String blockName, String foldKey, String label) {}

  private static StringBuilder head(String unit, Subject subject, boolean withEpisode) {
    StringBuilder header =
        new StringBuilder("[").append(unit).append(SEPARATOR).append(ORIGIN).append("] ");
    if (withEpisode) {
      header.append(subject.episode()).append("화").append(SEPARATOR);
    }
    header.append(subject.blockName()).append(SEPARATOR).append("대상 ").append(subject.foldKey());
    if (subject.label() != null
        && !subject.label().isBlank()
        && !subject.label().equals(subject.foldKey())) {
      header.append('(').append(subject.label()).append(')');
    }
    return header;
  }

  /** 항목 경로 — 빈 경로는 사실 자체의 필드다. */
  private static String itemPart(String path) {
    return path.isEmpty() ? SEPARATOR + "사실 자체" : SEPARATOR + "항목 " + path;
  }

  private static String tail(StringBuilder header, int replaced, String reason) {
    if (replaced > 0) {
      header.append(SEPARATOR).append("대신한 명령 %d건".formatted(replaced));
    }
    return header.append(" | 사유: ").append(reason == null ? NO_REASON : reason).toString();
  }

  private static String clip(ObjectMapper objectMapper, JsonNode value) {
    String text = objectMapper.writeValueAsString(value);
    return text.length() <= VALUE_MAX_LENGTH ? text : text.substring(0, VALUE_MAX_LENGTH) + "…";
  }
}
