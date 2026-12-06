package com.yris.admin.blocklayout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.admin.blocklayout.dto.interdomain.result.BlockLayoutResult;
import com.yris.admin.blocklayout.dto.interdomain.result.EpisodeBlockLayoutResult;
import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.blocklayout.service.BlockLayerReader.LayerSnapshot;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.BlockType;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 구성 조회의 조립 규칙 — 표준 10종 뼈대에 그 층의 값과 생성 여부를 얹는다.
 *
 * <p>데이터베이스를 세우지 않는 것은 여기서 보는 것이 <strong>조립</strong>이기 때문이다. 두 논리 DB에서 읽은 값이 실제로 그렇게 읽히는지는 통합 테스트가
 * 보고, 이 테스트는 그 값이 응답의 어느 자리로 가는지를 본다.
 */
class BlockLayoutReadServiceTest {

  private static final long ANIME_ID = 42L;
  private static final long EPISODE_ID = 812L;
  private static final Instant PUBLISHED_AT = Instant.parse("2026-08-14T02:11:00Z");

  private BlockLayerReader layerReader;
  private GeneratedBlockReader generatedBlockReader;
  private BlockLayoutReadService readService;

  @BeforeEach
  void setUp() {
    layerReader = mock(BlockLayerReader.class);
    generatedBlockReader = mock(GeneratedBlockReader.class);
    readService = new BlockLayoutReadService(layerReader, generatedBlockReader);
    when(layerReader.animeExists(ANIME_ID)).thenReturn(true);
    when(layerReader.episodeBelongsToAnime(ANIME_ID, EPISODE_ID)).thenReturn(true);
    when(generatedBlockReader.generatedBlockTypes(anyLong()))
        .thenReturn(Set.of(BlockType.values()));
  }

  @Nested
  @DisplayName("작품 기본 구성")
  class AnimeLayer {

    /** 케이스 1 — 「구성이 없다」와 「아무것도 고르지 않았다」를 응답에서 구분하지 않는다. */
    @Test
    @DisplayName("한 번도 반영된 적 없으면 10행 전부 고르지 않은 상태다")
    void neverPublishedYieldsTenUnselectedRows() {
      when(layerReader.findAnimeLayer(ANIME_ID)).thenReturn(Optional.empty());

      BlockLayoutResult result = readService.readAnimeBlockLayout(ANIME_ID);

      assertThat(result.publishedAt()).isNull();
      assertThat(result.blocks()).hasSize(10);
      assertThat(result.blocks()).allSatisfy(block -> assertThat(block.selected()).isFalse());
      assertThat(result.blocks()).allSatisfy(block -> assertThat(block.displayOrder()).isNull());
    }

    /** 케이스 2 — 고르지 않은 블록도 자기 줄을 가진다. 화면이 목록을 서버에 다시 묻지 않는다. */
    @Test
    @DisplayName("3종이 나가고 있어도 10행이 오고 그 3행만 고른 상태다")
    void alwaysTenRowsRegardlessOfSelection() {
      when(layerReader.findAnimeLayer(ANIME_ID)).thenReturn(Optional.of(threeSelected()));

      BlockLayoutResult result = readService.readAnimeBlockLayout(ANIME_ID);

      assertThat(result.blocks()).hasSize(10);
      assertThat(selectedCodes(result))
          .containsExactly("clue-board", "character-graph", "timeline");
      assertThat(result.publishedAt()).isEqualTo(PUBLISHED_AT);
    }

    /** 표준 순서는 열거의 선언 순서다 — 어드민이 무엇을 고르든 10종이 같은 자리에 선다. */
    @Test
    @DisplayName("뼈대의 순서는 표준 10종의 선언 순서다")
    void skeletonFollowsDeclarationOrder() {
      when(layerReader.findAnimeLayer(ANIME_ID)).thenReturn(Optional.of(threeSelected()));

      assertThat(readService.readAnimeBlockLayout(ANIME_ID).blocks())
          .extracting(BlockLayoutResult.Block::blockType)
          .containsExactly(
              Arrays.stream(BlockType.values()).map(BlockType::code).toArray(String[]::new));
    }

    /** 케이스 3 — 계약 뷰에 행이 없는 블록은 미생성이다. */
    @Test
    @DisplayName("만들어지지 않은 블록은 생성 여부가 거짓이다")
    void marksUngeneratedBlocks() {
      when(layerReader.findAnimeLayer(ANIME_ID)).thenReturn(Optional.empty());
      when(generatedBlockReader.generatedBlockTypes(ANIME_ID))
          .thenReturn(Set.of(BlockType.CLUE_BOARD));

      assertThat(readService.readAnimeBlockLayout(ANIME_ID).blocks())
          .filteredOn(BlockLayoutResult.Block::generated)
          .extracting(BlockLayoutResult.Block::blockType)
          .containsExactly("clue-board");
    }

    /** 케이스 6 — 블록마다 묻지 않는다. 블록이 열 종이든 한 종이든 왕복 수가 같다. */
    @Test
    @DisplayName("생성 여부는 작품당 질의 한 번이다")
    void asksGeneratedBlocksOncePerAnime() {
      when(layerReader.findAnimeLayer(ANIME_ID)).thenReturn(Optional.of(threeSelected()));

      readService.readAnimeBlockLayout(ANIME_ID);

      verify(generatedBlockReader, times(1)).generatedBlockTypes(ANIME_ID);
    }

    /** 케이스 29 — 없는 작품의 구성을 「비어 있음」으로 답하지 않는다. */
    @Test
    @DisplayName("없는 작품은 404 anime-not-found다")
    void rejectsMissingAnime() {
      when(layerReader.animeExists(ANIME_ID)).thenReturn(false);

      assertThatThrownBy(() -> readService.readAnimeBlockLayout(ANIME_ID))
          .isInstanceOf(BlockLayoutException.class)
          .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
          .isEqualTo(ErrorCode.ANIME_NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("회차 구성과 상속")
  class EpisodeLayer {

    /** 케이스 22 — 상속 중이면 작품 기본 구성의 값이 그대로 실려 온다. */
    @Test
    @DisplayName("구성 행이 없는 회차는 상속 중이고 작품 층 값을 내린다")
    void inheritsWhenNoOverrideRow() {
      when(layerReader.findEpisodeLayer(EPISODE_ID)).thenReturn(Optional.empty());
      when(layerReader.findAnimeLayer(ANIME_ID)).thenReturn(Optional.of(threeSelected()));

      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(ANIME_ID, EPISODE_ID);

      assertThat(result.inherited()).isTrue();
      assertThat(selectedCodes(result.layout()))
          .containsExactly("clue-board", "character-graph", "timeline");
    }

    /** 케이스 23 — 구성 행이 있으면 그것이 전부다. 두 층을 합치지 않는다. */
    @Test
    @DisplayName("구성 행이 있는 회차는 상속이 아니고 자기 값을 내린다")
    void usesOwnLayerWhenOverrideRowExists() {
      when(layerReader.findEpisodeLayer(EPISODE_ID))
          .thenReturn(Optional.of(snapshot(Map.of(BlockType.TIMELINE, 1))));

      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(ANIME_ID, EPISODE_ID);

      assertThat(result.inherited()).isFalse();
      assertThat(selectedCodes(result.layout())).containsExactly("timeline");
      verify(layerReader, times(0)).findAnimeLayer(anyLong());
    }

    /** 케이스 28 — 빈 배열 반영은 상속 복귀가 아니다. 항목 0개인 구성 행은 「아무것도 세우지 않는다」다. */
    @Test
    @DisplayName("항목이 0개인 구성 행은 상속이 아니다")
    void emptyOverrideRowIsNotInheritance() {
      when(layerReader.findEpisodeLayer(EPISODE_ID)).thenReturn(Optional.of(snapshot(Map.of())));

      EpisodeBlockLayoutResult result = readService.readEpisodeBlockLayout(ANIME_ID, EPISODE_ID);

      assertThat(result.inherited()).isFalse();
      assertThat(selectedCodes(result.layout())).isEmpty();
      verify(layerReader, times(0)).findAnimeLayer(anyLong());
    }

    /** 케이스 30 — 소속이 어긋나는 것과 아예 없는 것을 구분해 답하지 않는다. */
    @Test
    @DisplayName("그 작품에 속하지 않는 회차는 404 episode-not-found다")
    void rejectsEpisodeOfAnotherAnime() {
      when(layerReader.episodeBelongsToAnime(ANIME_ID, EPISODE_ID)).thenReturn(false);

      assertThatThrownBy(() -> readService.readEpisodeBlockLayout(ANIME_ID, EPISODE_ID))
          .isInstanceOf(BlockLayoutException.class)
          .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
          .isEqualTo(ErrorCode.EPISODE_NOT_FOUND);
    }
  }

  /**
   * 케이스 5·9 — 응답이 <strong>나가고 있는 구성 한 벌</strong>만 담는다.
   *
   * <p>필드 목록을 손으로 적는 것이 이 테스트의 값이다. 검수 상태·위험 신호는 다른 축이고(이 화면은 검수를 들이지 않는다), 편집본과 편집본·게시본 차이는 편집본을
   * 가진 쪽만 만들 수 있다(편집본은 어드민 화면에 있다). 어느 쪽이든 필드가 하나 늘면 그 순간 계약이 바뀐다.
   */
  @Test
  @DisplayName("블록 한 줄이 갖는 값은 넷뿐이다 — 검수도 편집본도 없다")
  void blockCarriesNothingBeyondTheFourContractValues() {
    assertThat(
            Arrays.stream(BlockLayoutResult.Block.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList())
        .containsExactly("blockType", "generated", "selected", "displayOrder");
  }

  /** 케이스 8 — 구성은 한국어·영어에 같은 값이 적용되므로 언어를 실을 자리가 없다. */
  @Test
  @DisplayName("조회에 언어를 실을 자리가 없다")
  void hasNoLanguageParameter() {
    assertThat(
            Arrays.stream(BlockLayoutReadService.class.getDeclaredMethods())
                .filter(method -> Modifier.isPublic(method.getModifiers()))
                .flatMap(method -> Arrays.stream(method.getParameterTypes()))
                .map(Class::getSimpleName))
        .as("언어를 나르려면 문자열 파라미터가 하나 더 있어야 한다")
        .doesNotContain("String");
  }

  private static LayerSnapshot threeSelected() {
    Map<BlockType, Integer> orders = new LinkedHashMap<>();
    orders.put(BlockType.CLUE_BOARD, 1);
    orders.put(BlockType.CHARACTER_GRAPH, 2);
    orders.put(BlockType.TIMELINE, 3);
    return snapshot(orders);
  }

  private static LayerSnapshot snapshot(Map<BlockType, Integer> orders) {
    return new LayerSnapshot(PUBLISHED_AT, orders);
  }

  /** 고른 블록만 자리 순으로 — 뼈대의 나머지 일곱 줄을 매번 적지 않기 위한 좁힘이다. */
  private static java.util.List<String> selectedCodes(BlockLayoutResult result) {
    return result.blocks().stream()
        .filter(BlockLayoutResult.Block::selected)
        .sorted(java.util.Comparator.comparingInt(BlockLayoutResult.Block::displayOrder))
        .map(BlockLayoutResult.Block::blockType)
        .toList();
  }
}
