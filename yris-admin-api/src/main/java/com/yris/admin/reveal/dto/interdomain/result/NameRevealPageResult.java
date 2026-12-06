package com.yris.admin.reveal.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 공개 회차 목록 한 쪽과 종류 칸별 묶음 수.
 *
 * @param items 이 쪽의 묶음 — 정렬은 조회가 끝냈다
 * @param page 1부터 센 쪽 번호
 * @param size 쪽 크기
 * @param totalCount 고른 종류 칸의 묶음 수 — 범위 밖 쪽에서도 실린다
 * @param personCount 인물 칸 묶음 수(검색어를 따른다)
 * @param abilityBattleCount 능력·전투 칸 묶음 수(검색어를 따른다)
 */
public record NameRevealPageResult(
    List<Group> items,
    int page,
    int size,
    long totalCount,
    long personCount,
    long abilityBattleCount) {

  public NameRevealPageResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 목록 한 줄 = 이름 묶음 하나.
   *
   * @param groupRef 경로에 싣는 묶음 참조
   * @param groupKey 묶음 키
   * @param kind 상세 순서 첫 줄의 종류
   * @param nameKo 한국어 이름. 없으면 {@code null}
   * @param nameEn 영어 이름. 없으면 {@code null}
   * @param surfaceCount 서로 다른 표기 수(한국어 표기 포함)
   * @param maskedCount 묶음 안 서로 다른 (판, 표기) 쌍의 수
   * @param firstAppearance 첫 등장 회차. 모르면 {@code null}
   * @param revealStart 상세 순서 첫 줄의 공개 회차. {@code null}은 끝까지 가림이다
   * @param revealUniform 줄들의 공개 회차가 모두 같은가
   * @param laterThanFirst 첫 등장보다 늦게 공개되는 줄이 있는가
   * @param pinned 사람이 고정한 줄이 있는가
   * @param lastHumanActor 가장 늦은 사람 기록의 행위자. 없으면 {@code null}
   * @param lastHumanAt 그 시각
   * @param recheck 새 표기가 붙어 고정이 풀린 줄이 있는가
   * @param recheckNote 그 안내 재료. 다시 확인 줄이 없으면 {@code null}
   * @param maskPending 다시 만들 뷰 기록이 남은 줄이 있는가
   */
  public record Group(
      String groupRef,
      String groupKey,
      String kind,
      String nameKo,
      String nameEn,
      long surfaceCount,
      int maskedCount,
      Integer firstAppearance,
      Integer revealStart,
      boolean revealUniform,
      boolean laterThanFirst,
      boolean pinned,
      String lastHumanActor,
      Instant lastHumanAt,
      boolean recheck,
      RecheckNote recheckNote,
      boolean maskPending) {}

  /**
   * 다시 확인 안내 재료.
   *
   * @param surfaces 늘어난 표기
   * @param releasedRevealStart 풀린 고정 값. {@code null}은 끝까지 가림이다
   */
  public record RecheckNote(List<String> surfaces, Integer releasedRevealStart) {

    public RecheckNote {
      surfaces = surfaces == null ? List.of() : List.copyOf(surfaces);
    }
  }
}
