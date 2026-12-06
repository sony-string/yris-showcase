package com.yris.admin.review.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 카드를 만든 회차별 사실 — 카드 대응의 {@code sources} 열을 읽는다.
 *
 * <p>상세 응답과 적재 판정이 같은 읽기를 쓴다. 화면이 고른 순번을 서버가 이 목록으로 다시 풀어야 화면이 회차·경로를 옮겨 적는 오기가 없다.
 */
final class CardSources {

  private CardSources() {}

  /**
   * 회차별 사실 하나.
   *
   * @param foldKey 그 사실의 저장 접기 키 — 카드의 접기 키와 다를 수 있다(표기별로 갈린 사실이 대표 하나로 묶인 카드)
   * @param episodeOrdinal 그 사실이 사는 회차
   * @param factPath 그 회차 사실 본문 안 카드 자리. 빈 문자열이면 사실 최상위다
   * @param fields 그 사실의 값 중 카드에 실제로 보이는 필드의 영어 값
   */
  record Source(String foldKey, int episodeOrdinal, String factPath, Map<String, Object> fields) {}

  /**
   * 읽는다.
   *
   * @return 출처가 아직 없으면 {@code null}
   */
  static List<Source> parse(ObjectMapper objectMapper, String json) {
    if (json == null || json.isBlank()) {
      return null;
    }
    JsonNode root = objectMapper.readTree(json);
    if (!root.isArray()) {
      return null;
    }
    List<Source> sources = new ArrayList<>();
    for (JsonNode node : root) {
      Map<String, Object> fields = new LinkedHashMap<>();
      JsonNode rawFields = node.path("fields");
      if (rawFields.isObject()) {
        rawFields
            .propertyNames()
            .forEach(
                name ->
                    fields.put(name, objectMapper.treeToValue(rawFields.get(name), Object.class)));
      }
      sources.add(
          new Source(
              node.path("fold_key").asString(""),
              node.path("episode_ordinal").asInt(),
              node.path("fact_path").asString(""),
              fields));
    }
    return sources;
  }
}
