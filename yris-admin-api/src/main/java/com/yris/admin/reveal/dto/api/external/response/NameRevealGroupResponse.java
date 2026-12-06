package com.yris.admin.reveal.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * {@code GET /v1/anime/{animeId}/name-reveals/{groupRef}} 응답 — 묶음 요약과 줄 전부.
 *
 * <p>409 {@code reveal-conflict}의 확장 속성 {@code rows}는 이 {@code rows}와 같은 모양이다.
 *
 * @param groupRef 경로에 싣는 묶음 참조
 * @param groupKey 묶음 키
 * @param kind 상세 순서 첫 줄의 종류
 * @param nameKo 한국어 이름
 * @param nameEn 영어 이름
 * @param firstAppearance 첫 등장 회차
 * @param lastBoundary 회차 고르기의 상한. 물질화된 뷰가 없으면 {@code null}
 * @param rows 줄 — 역할 순(레지스트리 → 로스터 → 별칭 → 자막 → 수기) → 이름 키 바이트 순
 */
public record NameRevealGroupResponse(
    String groupRef,
    String groupKey,
    String kind,
    String nameKo,
    String nameEn,
    Integer firstAppearance,
    Integer lastBoundary,
    List<Row> rows) {

  /**
   * 정책 줄 하나.
   *
   * @param nameKey 이름 키
   * @param kind 줄의 종류 — 한 묶음에 인물·능력 줄이 섞일 수 있다
   * @param role 줄 역할
   * @param source 출처
   * @param surfaces 줄 표기
   * @param displayKo 한국어 표기
   * @param revealStart 공개 회차. {@code null}은 끝까지 가림이다
   * @param basis 지금 값의 근거 — 저장 요청의 {@code seenBasis}로 그대로 돌려보낸다
   * @param pinned 사람이 고정했는가
   * @param lastHumanActor 마지막 사람 기록의 행위자
   * @param lastHumanAt 그 시각
   * @param recheck 새 표기가 붙어 고정이 풀렸는가
   * @param recheckSurfaces 늘어난 표기
   * @param recheckReleasedRevealStart 풀린 고정 값
   * @param maskedCount 이 줄 표기의 (판, 표기) 쌍의 수
   * @param maskPending 다시 만들 뷰 기록이 남았는가
   */
  public record Row(
      String nameKey,
      String kind,
      String role,
      String source,
      List<String> surfaces,
      String displayKo,
      Integer revealStart,
      String basis,
      boolean pinned,
      String lastHumanActor,
      Instant lastHumanAt,
      boolean recheck,
      List<String> recheckSurfaces,
      Integer recheckReleasedRevealStart,
      int maskedCount,
      boolean maskPending) {}
}
