package com.yris.admin.review.service;

import com.yris.admin.common.asset.AssetUrlAssembler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 인물 관계도 본문의 이미지 키에 에셋 도메인을 붙여, 검수 화면이 바로 그릴 수 있는 주소로 만든다.
 *
 * <p>파이프라인은 {@code view.characters[].image}에 완성 주소가 아니라 객체 키를 적는다. 그대로 내보내면 브라우저가 키를 어드민 웹 기준 상대
 * 경로로 읽어 SPA 폴백 HTML을 이미지로 받고, 모든 노드가 깨진다.
 *
 * <p><strong>검수 조회 응답에만 쓴다.</strong> 저장된 본문은 키 그대로여야 한다 — 도메인이 바뀌어도 저장된 판을 손대지 않는 것이 키를 저장하는 이유다.
 *
 * <p>넘겨받은 트리를 <strong>제자리에서</strong> 고친다. 요청마다 저장 원문에서 새로 읽은 트리라 다른 곳과 공유되지 않는다.
 */
@Component
class CharacterImageUrlResolver {

  private static final String CHARACTER_GRAPH = "character-graph";

  private final AssetUrlAssembler assetUrlAssembler;

  CharacterImageUrlResolver(AssetUrlAssembler assetUrlAssembler) {
    this.assetUrlAssembler = assetUrlAssembler;
  }

  /**
   * 주소를 만들 수 없으면(배포에 에셋 도메인이 없는 환경) 그 인물의 이미지 칸을 지운다. 화면은 이미지가 없는 인물을 이름 글자와 색으로 그리므로, 키가 그대로 남아 깨진
   * 이미지를 내는 것보다 낫다.
   */
  void resolve(String blockType, JsonNode payload) {
    if (!CHARACTER_GRAPH.equals(blockType) || payload == null) {
      return;
    }
    JsonNode characters = payload.path("view").path("characters");
    if (!characters.isArray()) {
      return;
    }
    for (JsonNode character : characters) {
      if (!(character instanceof ObjectNode node)) {
        continue;
      }
      JsonNode image = node.path("image");
      if (!image.isTextual() || image.stringValue().isBlank()) {
        continue;
      }
      String url = assetUrlAssembler.absoluteOrNull(image.stringValue());
      if (url == null) {
        node.remove("image");
      } else {
        node.put("image", url);
      }
    }
  }
}
