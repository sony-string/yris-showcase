package com.yris.admin.reveal.dto.api.external.response;

import com.yris.admin.common.dto.PageResponse;
import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/anime/{animeId}/name-reveals} 응답 — 공용 페이지 봉투 옆에 종류 칸별 묶음 수를 둔다.
 *
 * <p>봉투의 {@code totalCount}는 고른 종류 칸의 묶음 수다. 종류 칸 수 둘은 화면의 칩 «인물 n / 능력·전투 m»의 재료라 검색어를 따른다.
 *
 * @param page 이 쪽의 묶음과 쪽 정보
 * @param kindCounts 종류 칸별 묶음 수
 */
public record NameRevealPageResponse(PageResponse<GroupSummary> page, KindCounts kindCounts) {

  /**
   * 목록 한 줄 = 이름 묶음 하나. 값이 없는 자리는 {@code null}로 실린다.
   *
   * @param groupRef 경로에 싣는 묶음 참조
   * @param groupKey 묶음 키
   * @param kind 상세 순서 첫 줄의 종류
   * @param nameKo 한국어 이름
   * @param nameEn 영어 이름
   * @param surfaceCount 서로 다른 표기 수(한국어 표기 포함)
   * @param maskedCount 묶음 안 서로 다른 (판, 표기) 쌍의 수
   * @param firstAppearance 첫 등장 회차
   * @param revealStart 상세 순서 첫 줄의 공개 회차 — 균일하지 않아도 싣는다. {@code null}은 끝까지 가림이다
   * @param revealUniform 줄들의 공개 회차가 모두 같은가
   * @param laterThanFirst 첫 등장보다 늦게 공개되는 줄이 있는가
   * @param pinned 사람이 고정한 줄이 있는가
   * @param lastHumanActor 가장 늦은 사람 기록의 행위자
   * @param lastHumanAt 그 시각
   * @param recheck 새 표기가 붙어 고정이 풀린 줄이 있는가
   * @param recheckNote 그 안내 재료. {@code recheck}가 거짓이면 {@code null}
   * @param maskPending 다시 만들 뷰 기록이 남은 줄이 있는가
   */
  public record GroupSummary(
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
  public record RecheckNote(List<String> surfaces, Integer releasedRevealStart) {}

  /**
   * 종류 칸별 묶음 수.
   *
   * @param person 인물
   * @param abilityBattle 능력·전투
   */
  public record KindCounts(long person, long abilityBattle) {}
}
