package com.yris.admin.overview.service;

import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 단계 상태 사전을 API 표기로 옮긴다 — <strong>단계 이름은 두고 수치 이름만</strong> 바꾼다.
 *
 * <p>두 층의 소유자가 다르다. 바깥 층의 키(단계 아홉 종의 슬러그)는 파이프라인 어휘라 서버가 이름도 순서도 손대지 않는다 — 계약이 단계를 늘리면 그 값이 그대로 실려야
 * 하고, 어드민이 목록을 들고 있으면 늘어난 단계가 조용히 사라진다. 안쪽 층의 키(단계별 수치)는 화면과의 계약이라 API 표기를 따른다.
 *
 * <p><strong>아는 키만 골라 옮기지 않는다.</strong> 변환은 이름의 형태에만 걸리므로, 계약이 수치를 하나 더해도 그 값이 같은 규칙으로 실려 나간다 — 목록을
 * 들고 있으면 새 수치가 화면에 닿지 않고, 그 결손은 «값이 없다»로만 보여 원인을 되짚기 어렵다.
 *
 * <p>모양이 계약과 다른 값도 버리지 않는다. 단계 값이 객체가 아니면 그대로 통과시킨다 — 옮길 이름이 없다는 뜻이지 실행 이력을 못 그릴 이유는 아니다.
 */
@Service
public class StageStatesTranslator {

  private static final char WORD_SEPARATOR = '_';

  private final ObjectMapper objectMapper;

  public StageStatesTranslator(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * 단계 사전 하나.
   *
   * @param stageStates 계약 원문을 읽어 낸 값
   * @return 단계 이름은 원문 그대로, 단계별 수치 이름만 API 표기로 옮긴 값. 사전이 아니면 받은 값을 그대로 돌려준다
   */
  public JsonNode toApiKeys(JsonNode stageStates) {
    if (stageStates == null || !stageStates.isObject()) {
      return stageStates;
    }
    ObjectNode translated = objectMapper.createObjectNode();
    for (String stage : stageStates.propertyNames()) {
      translated.set(stage, translateStage(stageStates.get(stage)));
    }
    return translated;
  }

  private JsonNode translateStage(JsonNode stage) {
    if (stage == null || !stage.isObject()) {
      return stage;
    }
    ObjectNode translated = objectMapper.createObjectNode();
    for (String key : stage.propertyNames()) {
      translated.set(toCamelCase(key), stage.get(key));
    }
    return translated;
  }

  /** 밑줄로 이어진 이름을 낙타 표기로 — 밑줄이 없는 이름은 그대로다. */
  private static String toCamelCase(String key) {
    if (key.indexOf(WORD_SEPARATOR) < 0) {
      return key;
    }
    StringBuilder camel = new StringBuilder(key.length());
    boolean capitalizeNext = false;
    for (int index = 0; index < key.length(); index++) {
      char character = key.charAt(index);
      if (character == WORD_SEPARATOR) {
        capitalizeNext = camel.length() > 0;
        continue;
      }
      camel.append(capitalizeNext ? Character.toUpperCase(character) : character);
      capitalizeNext = false;
    }
    return camel.toString();
  }
}
