package com.yris.admin.blocklayout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.BlockType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 반영 요청 검증 — <strong>어휘와 순서를 지키는 유일한 자리</strong>.
 *
 * <p>블록 종류 컬럼에는 값 검사가 없다. 데이터베이스가 어휘 밖 값을 그대로 받으므로, 여기서 걸러지지 않은 값은 오류 없이 저장됐다가 사용자 화면에서 그 블록만 사라지는
 * 형태로만 드러난다 — 그 실패를 요청 시점으로 앞당기는 것이 이 검증의 전부다.
 *
 * <p>거절이 아니라 <strong>거절의 종류</strong>까지 본다. 화면은 슬러그로 문구를 고르므로 하나가 다른 슬러그로 새면 사유 표시가 사라진다.
 */
class BlockLayoutRequestValidatorTest {

  @Nested
  @DisplayName("블록 종류")
  class BlockTypes {

    @Test
    @DisplayName("표준 10종은 그대로 통과한다")
    void acceptsStandardVocabulary() {
      List<PublishBlockLayoutCommand.Item> items = new ArrayList<>();
      BlockType[] all = BlockType.values();
      for (int index = 0; index < all.length; index++) {
        items.add(new PublishBlockLayoutCommand.Item(all[index].code(), index + 1));
      }

      assertThat(BlockLayoutRequestValidator.validate(new PublishBlockLayoutCommand(items)))
          .extracting(PlacedBlock::blockType)
          .containsExactly(all);
    }

    /** 케이스 16 — 이 판정을 지는 것은 반영 요청 검증뿐이다(스키마에 값 검사가 없다). */
    @Test
    @DisplayName("표준 10종 밖은 400 invalid-request다")
    void rejectsUnknownBlockType() {
      assertThatThrownBy(() -> validateOne("unknown-block", 1))
          .isInstanceOf(BlockLayoutException.class)
          .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    /** 상수 이름은 계약값이 아니다 — 그것을 받아 주면 저장된 문자열이 파이프라인의 것과 갈린다. */
    @Test
    @DisplayName("열거 상수 이름은 계약값이 아니라 거절한다")
    void rejectsEnumConstantName() {
      assertThatThrownBy(() -> validateOne("CLUE_BOARD", 1))
          .isInstanceOf(BlockLayoutException.class);
    }

    @Test
    @DisplayName("블록 종류가 비면 거절한다")
    void rejectsMissingBlockType() {
      assertThatThrownBy(() -> validateOne(null, 1)).isInstanceOf(BlockLayoutException.class);
    }

    /** 케이스 17 — 데이터베이스 유일 제약에 닿기 전에 애플리케이션이 거른다. */
    @Test
    @DisplayName("같은 블록 종류가 두 번이면 거절한다")
    void rejectsDuplicateBlockType() {
      assertThatThrownBy(
              () ->
                  validate(
                      new PublishBlockLayoutCommand.Item("clue-board", 1),
                      new PublishBlockLayoutCommand.Item("clue-board", 2)))
          .isInstanceOf(BlockLayoutException.class)
          .hasMessageContaining("clue-board");
    }
  }

  @Nested
  @DisplayName("자리 번호")
  class DisplayOrders {

    @Test
    @DisplayName("1부터 빠짐없이 이어지면 통과하고, 자리 순으로 정렬돼 나온다")
    void acceptsContiguousOrders() {
      List<PlacedBlock> validated =
          validate(
              new PublishBlockLayoutCommand.Item("clue-board", 3),
              new PublishBlockLayoutCommand.Item("timeline", 1),
              new PublishBlockLayoutCommand.Item("character-graph", 2));

      assertThat(validated)
          .extracting(PlacedBlock::displayOrder)
          .as("저장 순서가 요청 순서에 좌우되지 않는다")
          .containsExactly(1, 2, 3);
      assertThat(validated)
          .extracting(PlacedBlock::blockType)
          .containsExactly(BlockType.TIMELINE, BlockType.CHARACTER_GRAPH, BlockType.CLUE_BOARD);
    }

    /** 케이스 14 — 빈 자리를 허용하면 순서를 바꾸는 쪽의 조작 규칙이 복잡해진다. */
    @Test
    @DisplayName("중간이 비면 거절한다")
    void rejectsGaps() {
      assertThatThrownBy(
              () ->
                  validate(
                      new PublishBlockLayoutCommand.Item("clue-board", 1),
                      new PublishBlockLayoutCommand.Item("timeline", 3),
                      new PublishBlockLayoutCommand.Item("character-graph", 7)))
          .isInstanceOf(BlockLayoutException.class)
          .hasMessageContaining("2 is missing");
    }

    /** 케이스 15 — 같은 자리에 둘이 서면 어느 쪽이 먼저인지가 조회 순서로 갈린다. */
    @Test
    @DisplayName("같은 값이 둘이면 거절한다")
    void rejectsDuplicateOrders() {
      assertThatThrownBy(
              () ->
                  validate(
                      new PublishBlockLayoutCommand.Item("clue-board", 1),
                      new PublishBlockLayoutCommand.Item("timeline", 1),
                      new PublishBlockLayoutCommand.Item("character-graph", 2)))
          .isInstanceOf(BlockLayoutException.class)
          .hasMessageContaining("appears more than once");
    }

    @Test
    @DisplayName("0부터 시작하거나 비어 있으면 거절한다")
    void rejectsZeroBasedOrMissingOrders() {
      assertThatThrownBy(
              () ->
                  validate(
                      new PublishBlockLayoutCommand.Item("clue-board", 0),
                      new PublishBlockLayoutCommand.Item("timeline", 1)))
          .isInstanceOf(BlockLayoutException.class);
      assertThatThrownBy(() -> validateOne("clue-board", null))
          .isInstanceOf(BlockLayoutException.class);
    }
  }

  @Nested
  @DisplayName("항목 배열")
  class Items {

    /** 케이스 12 — 아무 블록도 세우지 않겠다는 뜻이며 오류가 아니다. */
    @Test
    @DisplayName("빈 배열은 통과한다")
    void acceptsEmptyArray() {
      assertThat(BlockLayoutRequestValidator.validate(new PublishBlockLayoutCommand(List.of())))
          .isEmpty();
    }

    @Test
    @DisplayName("배열이 없으면 거절한다 — 빈 배열과 다르다")
    void rejectsMissingArray() {
      assertThatThrownBy(
              () -> BlockLayoutRequestValidator.validate(new PublishBlockLayoutCommand(null)))
          .isInstanceOf(BlockLayoutException.class)
          .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
    }
  }

  private static List<PlacedBlock> validate(PublishBlockLayoutCommand.Item... items) {
    return BlockLayoutRequestValidator.validate(new PublishBlockLayoutCommand(List.of(items)));
  }

  private static List<PlacedBlock> validateOne(String blockType, Integer displayOrder) {
    return BlockLayoutRequestValidator.validate(
        new PublishBlockLayoutCommand(
            java.util.Collections.singletonList(
                new PublishBlockLayoutCommand.Item(blockType, displayOrder))));
  }
}
