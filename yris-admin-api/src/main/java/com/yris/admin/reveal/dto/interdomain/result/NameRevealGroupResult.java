package com.yris.admin.reveal.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 공개 회차 묶음 하나 — 요약과 줄 전부.
 *
 * @param groupRef 경로에 싣는 묶음 참조
 * @param groupKey 묶음 키
 * @param kind 상세 순서 첫 줄의 종류
 * @param nameKo 한국어 이름. 없으면 {@code null}
 * @param nameEn 영어 이름. 없으면 {@code null}
 * @param firstAppearance 첫 등장 회차. 모르면 {@code null}
 * @param lastBoundary 회차 고르기의 상한(원어 활성 판의 최대 경계). 물질화된 뷰가 없으면 {@code null}
 * @param rows 줄 — 역할 순 → 이름 키 바이트 순
 */
public record NameRevealGroupResult(
    String groupRef,
    String groupKey,
    String kind,
    String nameKo,
    String nameEn,
    Integer firstAppearance,
    Integer lastBoundary,
    List<Row> rows) {

  public NameRevealGroupResult {
    rows = rows == null ? List.of() : List.copyOf(rows);
  }

  /**
   * 정책 줄 하나. 충돌 응답의 확장 속성도 이 모양이다.
   *
   * @param nameKey 이름 키
   * @param kind 줄의 종류
   * @param role 줄 역할
   * @param source 출처
   * @param surfaces 줄 표기
   * @param displayKo 한국어 표기. 레지스트리 줄이 아니거나 없으면 {@code null}
   * @param revealStart 공개 회차. {@code null}은 끝까지 가림이다
   * @param basis 지금 값의 근거 — 저장 요청의 열 때 본 근거로 그대로 돌아온다
   * @param pinned 사람이 고정했는가
   * @param lastHumanActor 마지막 사람 기록의 행위자. 없으면 {@code null}
   * @param lastHumanAt 그 시각
   * @param recheck 새 표기가 붙어 고정이 풀렸는가
   * @param recheckSurfaces 늘어난 표기. 다시 확인이 아니면 빈 목록
   * @param recheckReleasedRevealStart 풀린 고정 값. {@code null}은 끝까지 가림이거나 다시 확인이 아님이다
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
      boolean maskPending) {

    public Row {
      surfaces = surfaces == null ? List.of() : List.copyOf(surfaces);
      recheckSurfaces = recheckSurfaces == null ? List.of() : List.copyOf(recheckSurfaces);
    }
  }
}
