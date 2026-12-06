package com.yris.core.curation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;

import com.yris.core.curation.CurationFixtures.ItemRow;
import com.yris.core.curation.CurationFixtures.SectionRow;
import com.yris.core.support.GuideIntegrationTestSupport;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 큐레이션 카드의 {@code hasViewableGuide} — 가이드 준비 중 작품이 편성돼 있어도 카드가 회차 선택을 열지 않게 하는 값.
 *
 * <p>판정은 작품 목록과 같은 저장소를 읽으므로 가이드 통합 테스트의 support(게시본 저장소·실패 주입 스파이)를 그대로 쓴다.
 */
class CurationViewableGuideIntegrationTest extends GuideIntegrationTestSupport {

  private static final String ITEMS_URI = "/v1/curation-sections/{slug}/items";

  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private ObjectMapper objectMapper;

  @BeforeEach
  void publishSectionWithBothAnime() throws Exception {
    CurationFixtures fixtures = new CurationFixtures(jdbcTemplate);
    long sectionId =
        fixtures.insertPublishedSection(
            SectionRow.of("section", fixtures.insertTranslation("섹션", "Section")), 1);
    fixtures.insertItem(ItemRow.of(sectionId, frieren, 1));
    fixtures.insertItem(ItemRow.of(sectionId, konosuba, 2));
  }

  /** 부모의 정리가 작품을 지우기 전에 작품을 가리키는 편성을 먼저 걷는다. */
  @AfterEach
  void removeCuration() {
    jdbcTemplate.execute("DELETE FROM curation_item");
    jdbcTemplate.execute("DELETE FROM curation_published");
    jdbcTemplate.execute("DELETE FROM curation_section");
  }

  @Test
  @DisplayName("게시본이 있고 회차가 공개된 작품은 true, 게시본이 없는 작품은 false다")
  void flagFollowsTheMetaItem() throws Exception {
    views.putMeta(frieren, 14);

    JsonNode items = items();

    assertThat(items.get(0).get("hasViewableGuide").asBoolean()).isTrue();
    assertThat(items.get(1).get("hasViewableGuide").isBoolean()).isTrue();
    assertThat(items.get(1).get("hasViewableGuide").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("판정 저장소가 실패하면 섹션은 200으로 나가고 모든 카드가 true다")
  void failedLookupOpensEveryCard() throws Exception {
    doReturn(
            CompletableFuture.failedFuture(
                DynamoDbException.builder().message("throttled").build()))
        .when(viewRepository)
        .findPublishedCeilings(anyList());

    JsonNode items = items();

    assertThat(items.size()).isEqualTo(2);
    items.forEach(item -> assertThat(item.get("hasViewableGuide").asBoolean()).isTrue());
  }

  private JsonNode items() throws Exception {
    var result = mvc.get().uri(ITEMS_URI, "section").param("lang", "ko").exchange();
    assertThat(result).hasStatusOk();
    return objectMapper
        .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
        .get("items");
  }
}
