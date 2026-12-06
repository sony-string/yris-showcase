package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.GuideIntegrationTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 노출 구성이 사용자 응답에 반영된다 (SPEC-FDH-145-serving 케이스 1~16).
 *
 * <p>계약은 그대로이고 <strong>{@code blocks[]}에 무엇이 어떤 순서로 실리는지</strong>만 바뀐다. 그래서 확인할 것이 셋이다 — 어느 층이
 * 적용되는가, 그 구성대로 걸러지고 정렬되는가, 빈 결과가 오류가 아닌가.
 *
 * <p>부모 픽스처가 두 작품에 «10종 전부» 기본 구성을 깔아 두므로, 각 테스트는 자기가 보려는 구성만 다시 반영해 그 값을 덮는다.
 */
class GuideExposureIntegrationTest extends GuideIntegrationTestSupport {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** S1E3 — 통산 3. 이 클래스의 모든 조회가 이 회차를 본다. */
  private static final int SEASON = 1;

  private static final int EPISODE = 3;
  private static final int ABSOLUTE = 3;

  @Autowired private MeterRegistry meterRegistry;

  @Nested
  @DisplayName("어느 층을 적용하는가")
  class LayerSelection {

    /** 케이스 1 — 회차 구성이 없으면 작품 기본이 그대로 적용된다. */
    @Test
    @DisplayName("회차 구성이 없으면 작품 기본 구성이 적용된다")
    void inheritsAnimeLayer() {
      publishBlocks("clue-board", "character-graph", "timeline", "world-memo", "battle-record");
      publishAnimeLayout(frieren, List.of("timeline", "clue-board", "character-graph"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .containsExactly("timeline", "clue-board", "character-graph");
    }

    /** 케이스 2 — 회차 구성이 있으면 작품 구성은 보지 않는다. */
    @Test
    @DisplayName("회차 구성이 있으면 그것만 적용된다")
    void episodeLayerWins() {
      publishBlocks("clue-board", "character-graph", "timeline", "world-memo", "battle-record");
      publishAnimeLayout(
          frieren, List.of("timeline", "clue-board", "character-graph", "world-memo"));
      publishEpisodeLayout(frieren, SEASON, EPISODE, List.of("battle-record", "world-memo"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .containsExactly("battle-record", "world-memo");
    }

    /**
     * 케이스 3 — 두 층을 합치지 않는다.
     *
     * <p>회차 구성이 작품 구성의 부분집합이 아닐 때 드러난다. 합치는 구현이면 응답에 작품 쪽 블록이 섞여 나온다.
     */
    @Test
    @DisplayName("회차 구성이 작품 구성의 부분집합이 아니어도 회차 구성과 정확히 같다")
    void doesNotMergeLayers() {
      publishBlocks("clue-board", "character-graph", "timeline", "world-memo", "battle-record");
      publishAnimeLayout(frieren, List.of("clue-board", "character-graph", "timeline"));
      publishEpisodeLayout(frieren, SEASON, EPISODE, List.of("world-memo", "battle-record"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .containsExactly("world-memo", "battle-record");
    }

    /** 케이스 6·7 — 상속 복귀는 그 다음 조회부터 곧바로 작품 기본이다. */
    @Test
    @DisplayName("상속 복귀한 회차는 다음 조회부터 작품 기본을 따른다")
    void revertFallsBackToAnimeLayer() {
      publishBlocks("clue-board", "character-graph", "timeline");
      publishAnimeLayout(frieren, List.of("clue-board", "timeline"));
      publishEpisodeLayout(frieren, SEASON, EPISODE, List.of("character-graph"));
      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko"))).containsExactly("character-graph");

      revertEpisodeToInheritance(frieren, SEASON, EPISODE);

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .containsExactly("clue-board", "timeline");
    }

    /**
     * 케이스 11 · §8 — 항목 0개인 회차 구성은 「상속」이 아니다.
     *
     * <p>갈림의 기준이 항목 수라면 여기서 작품 구성 3종이 되살아난다. 기준은 구성 <strong>행</strong>의 존재다.
     */
    @Test
    @DisplayName("항목 0개인 회차 구성은 빈 응답이다 — 작품 구성으로 되돌아가지 않는다")
    void emptyEpisodeLayerIsNotInheritance() {
      publishBlocks("clue-board", "character-graph", "timeline");
      publishAnimeLayout(frieren, List.of("clue-board", "character-graph", "timeline"));
      publishEpisodeLayout(frieren, SEASON, EPISODE, List.of());

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko"))).isEmpty();
    }
  }

  @Nested
  @DisplayName("구성대로 거르고 세운다")
  class FilterAndOrder {

    /** 케이스 4 — 저장소 정렬 키가 아니라 구성이 순서를 정한다. */
    @Test
    @DisplayName("응답 순서가 구성 순서다 — 저장소 정렬의 역순이어도 그대로 나간다")
    void ordersByExposure() {
      publishBlocks("character-graph", "clue-board");
      publishAnimeLayout(frieren, List.of("clue-board", "character-graph"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .as("저장소는 character-graph 를 먼저 준다 — 구성이 그 순서를 뒤집는다")
          .containsExactly("clue-board", "character-graph");
    }

    /** 케이스 5 — 서버에 있는 것은 반영본뿐이다. 어드민이 고르는 중인 5종은 서버가 모른다. */
    @Test
    @DisplayName("반영본만 적용된다")
    void appliesOnlyPublishedLayout() {
      publishBlocks("clue-board", "character-graph", "timeline", "world-memo", "battle-record");
      publishAnimeLayout(frieren, List.of("clue-board", "character-graph", "timeline"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko"))).hasSize(3);
    }

    /** 케이스 8 — 구성에는 있는데 게시본에 없는 블록은 조용히 빠진다. */
    @Test
    @DisplayName("구성에 있고 게시본에 없는 블록은 빼고 나머지를 정상으로 내린다")
    void skipsBlocksMissingFromPublishedViews() {
      publishBlocks("clue-board", "timeline");
      publishAnimeLayout(frieren, List.of("clue-board", "season-summary", "timeline"));

      MvcTestResult result = getGuide(frieren, "1", "3", "ko");

      assertThat(result).hasStatus(HttpStatus.OK);
      assertThat(blockTypes(result)).containsExactly("clue-board", "timeline");
    }

    /** 케이스 9 — 게시본에 있고 구성에 없는 블록은 응답에서 빠진다. */
    @Test
    @DisplayName("구성에 없는 게시본 블록은 응답에 실리지 않는다")
    void dropsPublishedBlocksOutsideExposure() {
      publishBlocks("clue-board", "character-graph", "timeline", "world-memo", "battle-record");
      publishAnimeLayout(frieren, List.of("timeline", "world-memo"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .containsExactly("timeline", "world-memo");
    }

    /** 케이스 15 — 구성은 언어를 가리지 않는다. */
    @Test
    @DisplayName("한국어와 영어가 같은 블록을 같은 순서로 받는다")
    void appliesRegardlessOfLanguage() {
      views.putMeta(frieren, ABSOLUTE);
      for (String blockType : List.of("clue-board", "character-graph", "timeline")) {
        views.putSimpleBlock(frieren, "ko", ABSOLUTE, blockType);
        views.putSimpleBlock(frieren, "en", ABSOLUTE, blockType);
      }
      publishAnimeLayout(frieren, List.of("timeline", "clue-board"));

      assertThat(blockTypes(getGuide(frieren, "1", "3", "ko")))
          .isEqualTo(blockTypes(getGuide(frieren, "1", "3", "en")))
          .containsExactly("timeline", "clue-board");
    }

    /** 케이스 16 — 순서를 새 필드로 싣지 않는다. 순서는 배열 자체의 순서다. */
    @Test
    @DisplayName("응답 스키마가 그대로다 — 블록에 순서 필드가 붙지 않는다")
    void keepsResponseSchema() {
      publishBlocks("clue-board");
      publishAnimeLayout(frieren, List.of("clue-board"));

      JsonNode block = bodyJson(getGuide(frieren, "1", "3", "ko")).get("blocks").get(0);

      assertThat(block.propertyNames()).containsExactlyInAnyOrder("type", "view", "fillerOverlay");
    }
  }

  @Nested
  @DisplayName("빈 결과")
  class EmptyResult {

    /** 케이스 10 — 구성이 하나도 없으면 게시본이 있어도 빈 배열이다. */
    @Test
    @DisplayName("반영된 구성이 없으면 빈 블록 배열이 나간다")
    void noExposureYieldsEmptyBlocks() {
      publishBlocks("clue-board", "timeline");
      clearAnimeLayout(frieren);

      MvcTestResult result = getGuide(frieren, "1", "3", "ko");

      assertThat(result).hasStatus(HttpStatus.OK);
      assertThat(blockTypes(result)).isEmpty();
    }

    /** 케이스 13 — 「구성이 비었다」와 「게시본이 없다」를 응답이 구분하지 않는다. */
    @Test
    @DisplayName("구성이 비어 있는 응답과 게시본이 없는 응답이 같다")
    void emptyReasonsAreIndistinguishable() {
      publishBlocks("clue-board", "timeline");
      publishAnimeLayout(frieren, List.of());
      JsonNode emptyExposure = bodyJson(getGuide(frieren, "1", "3", "ko"));

      // 게시본 없음 — 같은 회차의 게시본만 지운다(작품 메타는 남겨야 조회가 성립한다).
      views.clean();
      views.putMeta(frieren, ABSOLUTE);
      publishAnimeLayout(frieren, List.of("clue-board", "timeline"));
      JsonNode noPublishedViews = bodyJson(getGuide(frieren, "1", "3", "ko"));

      assertThat(emptyExposure.get("blocks")).isEqualTo(noPublishedViews.get("blocks"));
      assertThat(emptyExposure).isEqualTo(noPublishedViews);
    }

    /** 케이스 12 — 게시본이 없어도 200이다. */
    @Test
    @DisplayName("게시본이 없으면 빈 블록 배열 · 200")
    void noPublishedViewsYieldsEmptyBlocks() {
      views.putMeta(frieren, ABSOLUTE);

      MvcTestResult result = getGuide(frieren, "1", "3", "ko");

      assertThat(result).hasStatus(HttpStatus.OK);
      assertThat(blockTypes(result)).isEmpty();
    }

    /**
     * 케이스 14 — 구성 누락은 증상이 원인에서 멀다. 관측점이 유일한 감지 수단이다.
     *
     * <p>게시본이 없어서 빈 것과 구별해야 하므로, 「게시본은 있는데 구성이 없다」일 때만 세어야 한다.
     */
    @Test
    @DisplayName("게시본이 있는데 구성이 없어 빈 배열이 나가면 관측 이벤트가 1건 오른다")
    void recordsSignalWhenExposureMissing() {
      publishBlocks("clue-board", "timeline");
      clearAnimeLayout(frieren);
      double before = exposureMissingCount();

      getGuide(frieren, "1", "3", "ko");

      assertThat(exposureMissingCount()).isEqualTo(before + 1);
    }

    /** 게시본 자체가 없는 빈 배열은 정상 상태다 — 그것까지 세면 지표가 「아직 안 만든 작품」으로 가득 찬다. */
    @Test
    @DisplayName("게시본이 없어서 빈 배열이면 관측 이벤트가 오르지 않는다")
    void doesNotRecordSignalWhenNothingPublished() {
      views.putMeta(frieren, ABSOLUTE);
      clearAnimeLayout(frieren);
      double before = exposureMissingCount();

      getGuide(frieren, "1", "3", "ko");

      assertThat(exposureMissingCount()).isEqualTo(before);
    }
  }

  /** 그 회차의 게시본을 심는다 — 메타(게시 상한)와 함께여야 조회가 성립한다. */
  private void publishBlocks(String... blockTypes) {
    views.putMeta(frieren, ABSOLUTE);
    for (String blockType : blockTypes) {
      views.putSimpleBlock(frieren, "ko", ABSOLUTE, blockType);
    }
  }

  private double exposureMissingCount() {
    var counter = meterRegistry.find("yris.guide.exposure.missing").counter();
    return counter == null ? 0 : counter.count();
  }

  private List<String> blockTypes(MvcTestResult result) {
    return bodyJson(result).get("blocks").valueStream().map(b -> b.get("type").asString()).toList();
  }

  private JsonNode bodyJson(MvcTestResult result) {
    return JSON.readTree(bodyOf(result));
  }
}
