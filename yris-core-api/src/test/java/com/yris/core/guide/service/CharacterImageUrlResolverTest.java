package com.yris.core.guide.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.common.asset.AssetProperties;
import com.yris.core.common.asset.AssetUrlFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 인물 관계도의 이미지 키 → 주소 조립 (SPEC-FDH-7-serving §2 「인물 이미지 주소 조립」).
 *
 * <p>Spring 컨텍스트를 띄우지 않는다 — 하는 일이 JSON 값 하나를 바꿔 끼우는 것이라, 모양별 분기는 여기서 보고 통합 테스트는 응답에 실리는지만 찍는다.
 */
class CharacterImageUrlResolverTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String KEY = "character/4/4:character:denji.699f94173503d68e.img";
  private static final String URL = "https://cdn.test.example/" + KEY;

  private final CharacterImageUrlResolver resolver =
      new CharacterImageUrlResolver(
          new AssetUrlFactory(new AssetProperties("https://cdn.test.example")), JSON);

  private JsonNode resolvedView(String viewJson) {
    return JSON.readTree(resolver.resolveView("character-graph", viewJson));
  }

  @Test
  @DisplayName("이미지 키가 있는 인물은 에셋 도메인을 붙인 절대 URL로 나간다")
  void turnsKeyIntoAbsoluteUrl() {
    JsonNode view =
        resolvedView(
            """
            {"characters":[{"name":"덴지","image":"%s"}]}
            """
                .formatted(KEY));

    assertThat(view.get("characters").get(0).get("image").asString()).isEqualTo(URL);
  }

  /** 화면은 이미지가 없는 인물을 이름 글자와 색으로 그린다 — 없는 값을 지어내지 않는다. */
  @Test
  @DisplayName("이미지 키가 없는 인물은 없는 채로 나간다")
  void leavesCharactersWithoutImage() {
    JsonNode view =
        resolvedView(
            """
            {"characters":[{"name":"마키마"}]}
            """);

    assertThat(view.get("characters").get(0).has("image")).isFalse();
  }

  /** base만 남은 URL은 이미지가 아니라 CDN 루트를 가리킨다. */
  @Test
  @DisplayName("이미지 키가 빈 문자열이면 그 필드를 뺀다")
  void dropsBlankKey() {
    JsonNode view =
        resolvedView(
            """
            {"characters":[{"name":"포치타","image":" "}]}
            """);

    assertThat(view.get("characters").get(0).has("image")).isFalse();
  }

  @Test
  @DisplayName("이미지 외의 필드·배열 순서·모르는 필드는 그대로다")
  void keepsEverythingElse() {
    String viewJson =
        """
        {"animeTitle":"체인소 맨","imageMode":"image","futureKey":{"nested":[1,2]},
         "characters":[
           {"name":"덴지","alias":"덴지","image":"%s","relations":[{"characterName":"포치타","tag":["친구","호감"]}]},
           {"name":"포치타","unknown":true}],
         "relationType":[{"color":"#4338ca","name":"친구"}]}
        """
            .formatted(KEY);

    JsonNode expected = JSON.readTree(viewJson.replace(KEY, URL));

    assertThat(resolvedView(viewJson)).isEqualTo(expected);
  }

  @Test
  @DisplayName("필러 오버레이의 view에도 같은 규칙이 선다")
  void resolvesFillerOverlayView() {
    String overlay =
        resolver.resolveFillerOverlay(
            "character-graph",
            """
            {"view":{"characters":[{"name":"덴지","image":"%s"}]},"badge":"필러"}
            """
                .formatted(KEY));

    JsonNode resolved = JSON.readTree(overlay);
    assertThat(resolved.get("view").get("characters").get(0).get("image").asString())
        .isEqualTo(URL);
    assertThat(resolved.get("badge").asString()).isEqualTo("필러");
  }

  @Test
  @DisplayName("필러 오버레이가 없으면 없는 채로 둔다")
  void keepsAbsentFillerOverlay() {
    assertThat(resolver.resolveFillerOverlay("character-graph", null)).isNull();
  }

  /** 무변환 통과가 원칙이다(D-20) — 인물 관계도가 아닌 블록은 파싱조차 하지 않고 받은 문자열을 돌려준다. */
  @Test
  @DisplayName("인물 관계도가 아닌 블록은 받은 문자열 그대로다")
  void passesOtherBlocksThrough() {
    String viewJson =
        """
        {"characters":[{"name":"덴지","image":"%s"}]}
        """
            .formatted(KEY);

    assertThat(resolver.resolveView("battle-record", viewJson)).isSameAs(viewJson);
    assertThat(resolver.resolveFillerOverlay("battle-record", viewJson)).isSameAs(viewJson);
  }

  /** 모양이 어긋난 본문을 고쳐 쓰지 않는다 — 그 블록을 숨길지는 화면의 스키마 검증이 정한다. */
  @Test
  @DisplayName("characters가 배열이 아니거나 image가 문자열이 아니면 손대지 않는다")
  void leavesMalformedShapesAlone() {
    String notArray = "{\"characters\":\"broken\"}";
    String notText = "{\"characters\":[{\"name\":\"덴지\",\"image\":42},\"문자열 항목\"]}";

    assertThat(resolvedView(notArray)).isEqualTo(JSON.readTree(notArray));
    assertThat(resolvedView(notText)).isEqualTo(JSON.readTree(notText));
  }
}
