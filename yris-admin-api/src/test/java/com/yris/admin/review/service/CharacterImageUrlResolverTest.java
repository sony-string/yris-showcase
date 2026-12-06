package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.asset.AssetUrlAssembler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 검수 화면에 나가는 인물 관계도 본문이 <strong>이미지 칸만</strong> 완성 주소로 바뀌는가.
 *
 * <p>키가 그대로 나가면 브라우저가 어드민 웹 기준 상대 경로로 읽어 모든 노드가 깨진다. 반대로 이미지 밖의 칸이나 다른 블록이 바뀌면 화면이 그리는 판이 저장된 판과
 * 달라진다.
 */
class CharacterImageUrlResolverTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private final CharacterImageUrlResolver resolver =
      new CharacterImageUrlResolver(new AssetUrlAssembler("https://asset.test"));

  @Test
  @DisplayName("인물의 이미지 키에 에셋 도메인을 붙이고 다른 칸은 그대로 둔다")
  void resolvesCharacterImages() {
    JsonNode payload =
        read(
            """
            {"view": {"imageMode": "image", "characters": [
              {"name": "리바이", "image": "character/3/3:character:levi.d8ee.img", "color": "#111"},
              {"name": "한지", "color": "#222"},
              {"name": "엘런", "image": ""}
            ]}}
            """);

    resolver.resolve("character-graph", payload);

    assertThat(payload)
        .isEqualTo(
            read(
                """
                {"view": {"imageMode": "image", "characters": [
                  {"name": "리바이", "image": "https://asset.test/character/3/3:character:levi.d8ee.img", "color": "#111"},
                  {"name": "한지", "color": "#222"},
                  {"name": "엘런", "image": ""}
                ]}}
                """));
  }

  /** 다른 블록에 같은 이름의 칸이 생겨도 그 값의 뜻을 이 변환이 알지 못한다. */
  @Test
  @DisplayName("인물 관계도가 아닌 블록은 건드리지 않는다")
  void ignoresOtherBlocks() {
    String json = "{\"view\": {\"characters\": [{\"image\": \"character/3/x.img\"}]}}";
    JsonNode payload = read(json);

    resolver.resolve("clue-board", payload);

    assertThat(payload).isEqualTo(read(json));
  }

  /** 에셋 도메인이 없는 환경에서 키를 남기면 깨진 이미지가 되고, 화면은 이미지 없는 인물을 이름 글자로 그린다. */
  @Test
  @DisplayName("배포에 에셋 도메인이 없으면 이미지 칸을 뺀다")
  void dropsImageWithoutConfiguredBase() {
    CharacterImageUrlResolver withoutBase =
        new CharacterImageUrlResolver(new AssetUrlAssembler(""));
    JsonNode payload =
        read(
            "{\"view\": {\"characters\": [{\"name\": \"리바이\", \"image\": \"character/3/levi.img\"}]}}");

    withoutBase.resolve("character-graph", payload);

    assertThat(payload).isEqualTo(read("{\"view\": {\"characters\": [{\"name\": \"리바이\"}]}}"));
  }

  @Test
  @DisplayName("인물 목록이 없거나 배열이 아니면 아무 일도 하지 않는다")
  void toleratesMissingCharacters() {
    JsonNode missing = read("{\"view\": {}}");
    JsonNode notArray = read("{\"view\": {\"characters\": \"x\"}}");

    resolver.resolve("character-graph", missing);
    resolver.resolve("character-graph", notArray);
    resolver.resolve("character-graph", null);

    assertThat(missing).isEqualTo(read("{\"view\": {}}"));
    assertThat(notArray).isEqualTo(read("{\"view\": {\"characters\": \"x\"}}"));
  }

  private static JsonNode read(String json) {
    return MAPPER.readTree(json);
  }
}
