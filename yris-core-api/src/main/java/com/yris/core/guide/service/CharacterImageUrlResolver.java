package com.yris.core.guide.service;

import com.yris.core.common.asset.AssetUrlFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 인물 관계도 본문의 이미지 키에 에셋 도메인을 붙여, 화면이 바로 그릴 수 있는 주소로 만든다 (SPEC-FDH-7-serving §2 「인물 이미지 주소 조립」).
 *
 * <p>게시본은 {@code view.characters[].image}에 완성 주소가 아니라 S3 객체 키를 싣는다 — 도메인은 데이터가 아니라 배포 설정이라, 도메인이
 * 바뀌어도 게시본을 다시 쓰지 않게 하려는 것이다. 키를 주소로 바꾸는 주체는 서빙이고(SD-8), 조립 규칙은 커버와 같은 {@link AssetUrlFactory}다.
 *
 * <p><b>무변환 통과의 유일한 예외다</b>(D-20). 그래서 좁게 둔다: 인물 관계도 블록의 {@code image} 값 하나만 바꿔 끼우고, 그 밖의 필드·배열
 * 순서·모르는 필드는 그대로다. 다른 블록은 파싱조차 하지 않고 받은 문자열을 돌려준다.
 *
 * <p>게이팅과 무관하다 — 어느 인물의 이미지가 실릴지는 게시 시점에 끝났고(D-17), 여기는 실려 온 키의 표기만 바꾼다.
 */
@Component
@RequiredArgsConstructor
class CharacterImageUrlResolver {

  private static final String CHARACTER_GRAPH = "character-graph";

  private final AssetUrlFactory assetUrlFactory;
  private final ObjectMapper objectMapper;

  /** 블록의 {@code view} JSON. */
  String resolveView(String blockType, String viewJson) {
    if (!CHARACTER_GRAPH.equals(blockType)) {
      return viewJson;
    }
    JsonNode view = objectMapper.readTree(viewJson);
    resolveCharacters(view);
    return view.toString();
  }

  /**
   * 블록의 {@code fillerOverlay} JSON — 본문이 {@code view} 아래에 같은 모양으로 들어 있다. 오버레이가 없으면 {@code null}
   * 그대로다.
   */
  String resolveFillerOverlay(String blockType, String fillerOverlayJson) {
    if (fillerOverlayJson == null || !CHARACTER_GRAPH.equals(blockType)) {
      return fillerOverlayJson;
    }
    JsonNode fillerOverlay = objectMapper.readTree(fillerOverlayJson);
    resolveCharacters(fillerOverlay.path("view"));
    return fillerOverlay.toString();
  }

  /**
   * 빈 키는 필드를 뺀다 — base만 남은 주소는 이미지가 아니라 CDN 루트를 가리키고, 화면은 이미지가 없는 인물을 이름 글자와 색으로 그리므로 그쪽이 낫다.
   *
   * <p>모양이 어긋난 값(배열이 아닌 {@code characters}, 문자열이 아닌 {@code image})은 고쳐 쓰지 않는다. 그 블록을 숨길지는 화면의 스키마
   * 검증이 정한다.
   */
  private void resolveCharacters(JsonNode view) {
    JsonNode characters = view.path("characters");
    if (!characters.isArray()) {
      return;
    }
    for (JsonNode character : characters) {
      if (!(character instanceof ObjectNode node)) {
        continue;
      }
      JsonNode image = node.path("image");
      if (!image.isString()) {
        continue;
      }
      if (image.stringValue().isBlank()) {
        node.remove("image");
      } else {
        node.put("image", assetUrlFactory.absoluteUrl(image.stringValue()));
      }
    }
  }
}
