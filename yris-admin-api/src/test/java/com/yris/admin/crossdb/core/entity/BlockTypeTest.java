package com.yris.admin.crossdb.core.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 블록 종류 어휘를 지키는 <strong>유일한 자리</strong>.
 *
 * <p>데이터베이스는 이 값을 검사하지 않는다 — 컬럼이 값 목록 없는 {@code VARCHAR}이고, 허용값 판정을 앱 레이어에 두는 것이 백엔드 공통 규약이다({@code
 * yris-docs/context/backend/conventions.md}). 그래서 이 열거가 틀리면 막아 줄 것이 아무것도 없다.
 *
 * <p><strong>기대값을 손으로 적는 것이 이 테스트의 값이다.</strong> 열거를 읽어 와 자기 자신과 대조하면 오타가 양쪽에 함께 들어가 공허하게 통과한다. 목록의
 * 원천은 파이프라인 렌더 계약({@code yris-guide-generator/contracts/fe-view/})의 스키마 파일 이름이다.
 */
class BlockTypeTest {

  /** 계약값 10종 — 순서까지 렌더 계약의 번호 순서(01~10)와 같다. */
  private static final List<String> CONTRACT_CODES =
      List.of(
          "episode-summary",
          "character-graph",
          "season-summary",
          "clue-board",
          "timeline",
          "music-releases",
          "world-memo",
          "battle-record",
          "deduction-board",
          "ability-table");

  /**
   * 어휘가 계약과 같고, 선언 순서도 같다.
   *
   * <p>순서까지 보는 이유는 그것이 노출 설정 화면의 기본 순서이기 때문이다 — 어드민이 아무것도 고르지 않아도 10종이 이 차례로 선다.
   */
  @Test
  @DisplayName("계약값 10종이 순서까지 그대로다")
  void vocabularyMatchesTheContract() {
    assertThat(BlockType.values())
        .extracting(BlockType::code)
        .as("파이프라인 계약 뷰·게시본이 같은 문자열로 블록을 가리킨다 — 한쪽만 바뀌면 그 블록이 조용히 사라진다")
        .containsExactlyElementsOf(CONTRACT_CODES);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "episode-summary",
        "character-graph",
        "season-summary",
        "clue-board",
        "timeline",
        "music-releases",
        "world-memo",
        "battle-record",
        "deduction-board",
        "ability-table"
      })
  @DisplayName("계약값은 자기 열거로 되돌아온다")
  void everyContractCodeResolves(String code) {
    assertThat(BlockType.tryFrom(code))
        .isPresent()
        .get()
        .extracting(BlockType::code)
        .isEqualTo(code);
  }

  @Test
  @DisplayName("어휘 밖 값은 빈 값이다 — 반영 요청 검증이 여기서 400을 만든다")
  void unknownCodeIsEmpty() {
    assertThat(BlockType.tryFrom("unknown-block")).isEmpty();
    assertThat(BlockType.tryFrom("")).isEmpty();
  }

  /**
   * <strong>상수 이름은 계약값이 아니다.</strong>
   *
   * <p>{@code @Enumerated(EnumType.STRING)}으로 매핑했다면 저장됐을 값이 바로 이것이다. 그 값이 어휘가 아님을 고정해 두면, 누군가 변환기를
   * 걷어내고 기본 매핑으로 되돌릴 때 이 테스트가 먼저 깨진다.
   */
  @Test
  @DisplayName("상수 이름으로는 조회되지 않는다")
  void constantNameIsNotAContractCode() {
    assertThat(BlockType.tryFrom("EPISODE_SUMMARY")).isEmpty();
  }
}
