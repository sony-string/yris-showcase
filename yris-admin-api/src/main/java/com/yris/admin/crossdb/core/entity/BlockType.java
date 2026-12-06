package com.yris.admin.crossdb.core.entity;

import java.util.Arrays;
import java.util.Optional;

/**
 * 가이드 표준 블록 10종 — 노출 구성이 고를 수 있는 어휘 전량.
 *
 * <p><strong>선언 순서가 화면의 기본 순서다.</strong> 노출 설정 화면은 어드민이 무엇을 고르든 10종을 항상 같은 자리에 세우고, 그 뼈대를 이 순서가
 * 만든다. 순서를 바꾸면 화면의 블록 목록이 함께 흔들린다.
 *
 * <p><strong>상수 이름이 아니라 {@link #code()}가 저장·전송되는 값이다.</strong> 값이 하이픈을 포함해 상수 이름으로 표현할 수 없어
 * {@code @Enumerated}를 쓸 수 없다 — 매핑은 {@link BlockTypeConverter}가 진다. API 경계에서도 이 문자열을 그대로 쓴다.
 *
 * <p>어휘의 원천은 가이드 생성 파이프라인의 렌더 계약({@code yris-guide-generator/contracts/fe-view/})이고 이 열거는 그 사본이다.
 * 파이프라인 DB의 검수 계약 뷰가 같은 문자열로 블록을 가리키므로, 한쪽만 바뀌면 「그 블록은 아직 생성되지 않았다」로 조용히 잠긴다.
 */
public enum BlockType {
  EPISODE_SUMMARY("episode-summary"),
  CHARACTER_GRAPH("character-graph"),
  SEASON_SUMMARY("season-summary"),
  CLUE_BOARD("clue-board"),
  TIMELINE("timeline"),
  MUSIC_RELEASES("music-releases"),
  WORLD_MEMO("world-memo"),
  BATTLE_RECORD("battle-record"),
  DEDUCTION_BOARD("deduction-board"),
  ABILITY_TABLE("ability-table");

  private final String code;

  BlockType(String code) {
    this.code = code;
  }

  /** 저장·전송되는 문자열. 사람이 읽는 이름이 아니라 계약값이다. */
  public String code() {
    return code;
  }

  /**
   * 계약값을 열거로 되돌린다 — 어휘 밖이면 빈 값이다.
   *
   * <p>예외가 아니라 {@link Optional}인 이유는 이 메서드의 주 호출자가 <strong>요청 검증</strong>이기 때문이다. 어휘 밖 값은 어드민이 보낸
   * 잘못된 요청이라 400으로 돌려줄 대상이지 서버 오류가 아니다. 저장된 값을 되돌리는 쪽(매핑)은 비어 있을 수 없으므로 그쪽에서 예외로 바꾼다.
   */
  public static Optional<BlockType> tryFrom(String code) {
    return Arrays.stream(values()).filter(blockType -> blockType.code.equals(code)).findFirst();
  }
}
