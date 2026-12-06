package com.yris.admin.blocklayout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.BlockType;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 반영이 <strong>무엇을 먼저 보는가</strong> — 검증 → 대상 실존 → 생성 여부 → 쓰기.
 *
 * <p>앞의 셋 중 하나라도 걸리면 쓰기 경로에 아예 닿지 않는다는 것이 이 테스트의 요점이다. 반영은 층 단위 전량 교체라, 검사를 통과한 절반만 반영되면 어드민이 보낸 적
 * 없는 구성이 사용자에게 나간다.
 */
class BlockLayoutServiceTest {

  private static final long ANIME_ID = 42L;
  private static final long EPISODE_ID = 812L;

  private BlockLayerReader layerReader;
  private BlockLayerWriter layerWriter;
  private GeneratedBlockReader generatedBlockReader;
  private GuidePageCache guidePageCache;
  private BlockLayoutService blockLayoutService;

  @BeforeEach
  void setUp() {
    layerReader = mock(BlockLayerReader.class);
    layerWriter = mock(BlockLayerWriter.class);
    generatedBlockReader = mock(GeneratedBlockReader.class);
    guidePageCache = mock(GuidePageCache.class);
    blockLayoutService =
        new BlockLayoutService(layerReader, layerWriter, generatedBlockReader, guidePageCache);
    when(layerReader.animeExists(ANIME_ID)).thenReturn(true);
    when(layerReader.episodeBelongsToAnime(ANIME_ID, EPISODE_ID)).thenReturn(true);
    when(generatedBlockReader.generatedBlockTypes(ANIME_ID))
        .thenReturn(Set.of(BlockType.CLUE_BOARD, BlockType.TIMELINE));
  }

  /** 케이스 10 — 응답의 수는 그 층에 실제로 들어간 항목 수다. */
  @Test
  @DisplayName("반영은 검증을 통과한 항목을 그대로 쓰기에 넘긴다")
  void passesValidatedItemsToTheWriter() {
    when(layerWriter.replaceAnimeLayer(anyLong(), any())).thenReturn(2);

    assertThat(
            blockLayoutService
                .publishAnimeBlockLayout(ANIME_ID, command("clue-board", 1, "timeline", 2))
                .appliedBlockCount())
        .isEqualTo(2);
    verify(layerWriter)
        .replaceAnimeLayer(
            ANIME_ID,
            List.of(
                new PlacedBlock(BlockType.CLUE_BOARD, 1), new PlacedBlock(BlockType.TIMELINE, 2)));
  }

  /** 케이스 16 — 어휘 검증이 대상 실존 확인보다 먼저다. 잘못된 본문은 어느 작품에도 쓰이지 않는다. */
  @Test
  @DisplayName("어휘 밖 블록이면 데이터베이스를 아예 건드리지 않는다")
  void rejectsUnknownBlockTypeBeforeTouchingAnything() {
    assertThatThrownBy(
            () -> blockLayoutService.publishAnimeBlockLayout(ANIME_ID, command("unknown-block", 1)))
        .isInstanceOf(BlockLayoutException.class)
        .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);

    verifyNoInteractions(layerWriter);
    verifyNoInteractions(generatedBlockReader);
  }

  /** 케이스 18 — 그 층은 변하지 않고, 거부된 블록 종류가 응답에 실린다. */
  @Test
  @DisplayName("미생성 블록이 하나라도 있으면 409이고 그 층은 변하지 않는다")
  void rejectsUngeneratedBlocks() {
    assertThatThrownBy(
            () ->
                blockLayoutService.publishAnimeBlockLayout(
                    ANIME_ID, command("clue-board", 1, "world-memo", 2)))
        .isInstanceOf(BlockLayoutException.class)
        .satisfies(
            exception -> {
              BlockLayoutException failure = (BlockLayoutException) exception;
              assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.BLOCK_NOT_GENERATED);
              assertThat(failure.getProperties())
                  .containsEntry("blockTypes", List.of("world-memo"));
            });

    verifyNoInteractions(layerWriter);
  }

  /** 승인 전 블록도 고를 수 있다(케이스 7)의 뒷면 — 판정 재료는 검수 상태가 아니라 「행이 있는가」다. */
  @Test
  @DisplayName("빈 반영은 생성 여부를 아예 묻지 않는다")
  void skipsTheContractViewForEmptyPublishes() {
    blockLayoutService.publishAnimeBlockLayout(ANIME_ID, new PublishBlockLayoutCommand(List.of()));

    verifyNoInteractions(generatedBlockReader);
    verify(layerWriter).replaceAnimeLayer(ANIME_ID, List.of());
  }

  @Test
  @DisplayName("없는 작품에 반영하면 404 anime-not-found다")
  void rejectsPublishToMissingAnime() {
    when(layerReader.animeExists(ANIME_ID)).thenReturn(false);

    assertThatThrownBy(
            () -> blockLayoutService.publishAnimeBlockLayout(ANIME_ID, command("clue-board", 1)))
        .isInstanceOf(BlockLayoutException.class)
        .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
        .isEqualTo(ErrorCode.ANIME_NOT_FOUND);

    verifyNoInteractions(layerWriter);
  }

  /** 케이스 21 — 한 요청은 한 층만 반영한다. */
  @Test
  @DisplayName("작품 반영은 회차 층을 건드리지 않는다")
  void animePublishNeverTouchesTheEpisodeLayer() {
    blockLayoutService.publishAnimeBlockLayout(ANIME_ID, command("clue-board", 1));

    verify(layerWriter, times(1)).replaceAnimeLayer(anyLong(), any());
    verify(layerWriter, never()).replaceEpisodeLayer(anyLong(), any());
    verify(layerWriter, never()).revertEpisodeToInheritance(anyLong());
  }

  /** 케이스 24 — 회차 반영도 마찬가지다. */
  @Test
  @DisplayName("회차 반영은 작품 층을 건드리지 않는다")
  void episodePublishNeverTouchesTheAnimeLayer() {
    blockLayoutService.publishEpisodeBlockLayout(ANIME_ID, EPISODE_ID, command("timeline", 1));

    verify(layerWriter, times(1))
        .replaceEpisodeLayer(EPISODE_ID, List.of(new PlacedBlock(BlockType.TIMELINE, 1)));
    verify(layerWriter, never()).replaceAnimeLayer(anyLong(), any());
  }

  /** 케이스 27 — 지울 구성 행이 없어도 실패가 아니다. 그 판정은 삭제 질의가 스스로 진다. */
  @Test
  @DisplayName("상속 복귀는 대상 확인 뒤 삭제 하나로 끝난다")
  void revertDeletesTheOverrideRow() {
    blockLayoutService.revertEpisodeToInheritance(ANIME_ID, EPISODE_ID);

    verify(layerWriter).revertEpisodeToInheritance(EPISODE_ID);
    verifyNoInteractions(generatedBlockReader);
  }

  @Test
  @DisplayName("남의 작품의 회차에는 반영도 상속 복귀도 되지 않는다")
  void rejectsEpisodeOfAnotherAnime() {
    when(layerReader.episodeBelongsToAnime(ANIME_ID, EPISODE_ID)).thenReturn(false);

    assertThatThrownBy(
            () ->
                blockLayoutService.publishEpisodeBlockLayout(
                    ANIME_ID, EPISODE_ID, command("timeline", 1)))
        .isInstanceOf(BlockLayoutException.class)
        .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
        .isEqualTo(ErrorCode.EPISODE_NOT_FOUND);
    assertThatThrownBy(() -> blockLayoutService.revertEpisodeToInheritance(ANIME_ID, EPISODE_ID))
        .isInstanceOf(BlockLayoutException.class);

    verifyNoInteractions(layerWriter);
  }

  @Test
  @DisplayName("작품·회차 반영과 상속 복귀는 쓰기가 끝나면 그 작품의 가이드 페이지 캐시를 지운다")
  void invalidatesGuidePagesAfterEachWrite() {
    blockLayoutService.publishAnimeBlockLayout(ANIME_ID, command("timeline", 1));
    blockLayoutService.publishEpisodeBlockLayout(ANIME_ID, EPISODE_ID, command("timeline", 1));
    blockLayoutService.revertEpisodeToInheritance(ANIME_ID, EPISODE_ID);

    verify(guidePageCache, times(3)).invalidate(ANIME_ID);
  }

  @Test
  @DisplayName("검사에서 걸려 아무것도 바뀌지 않았으면 캐시를 지우지 않는다")
  void rejectedWriteLeavesTheCacheAlone() {
    assertThatThrownBy(
            () -> blockLayoutService.publishAnimeBlockLayout(ANIME_ID, command("unknown-block", 1)))
        .isInstanceOf(BlockLayoutException.class);

    verifyNoInteractions(guidePageCache);
  }

  private static PublishBlockLayoutCommand command(Object... blockTypeAndOrder) {
    List<PublishBlockLayoutCommand.Item> items = new java.util.ArrayList<>();
    for (int index = 0; index < blockTypeAndOrder.length; index += 2) {
      items.add(
          new PublishBlockLayoutCommand.Item(
              (String) blockTypeAndOrder[index], (Integer) blockTypeAndOrder[index + 1]));
    }
    return new PublishBlockLayoutCommand(items);
  }
}
