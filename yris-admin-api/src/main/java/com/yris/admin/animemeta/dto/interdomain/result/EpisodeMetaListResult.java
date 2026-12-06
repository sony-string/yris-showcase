package com.yris.admin.animemeta.dto.interdomain.result;

import java.util.List;

/**
 * 회차 제목 목록 — <strong>전량</strong>이다. 쪽 나누기는 화면이 한다.
 *
 * <p>서버가 쪽을 나누지 않는 이유는 화면의 기본 상태가 「처리 대상만」이라서다. 서버가 나누면 쪽마다 보이는 행 수가 들쭉날쭉해지고, 처리 대상이 뒤쪽에 몰린 작품은 첫
 * 쪽이 빈 화면이 된다.
 *
 * @param items 회차 전량 — 통산 회차 오름차순. 0건이면 빈 목록이고 그것도 정상이다
 * @param totalCount 회차 수
 * @param pendingCount 반영이 끝나지 않은 회차 수 — 화면이 「처리 대상 n건 · 반영 완료 m건 / 전체 N건」을 그리는 재료다
 */
public record EpisodeMetaListResult(List<Episode> items, int totalCount, int pendingCount) {

  /**
   * 회차 한 줄 — 수집값과 서빙값을 <strong>각각 따로</strong> 싣고 판정한 상태를 함께 싣는다.
   *
   * <p>두 값을 화면이 비교해 상태를 만들지 않는다. 비교 규칙이 두 벌이 되면 같은 회차에 화면마다 다른 배지가 뜬다.
   *
   * @param episodeOrdinal 통산 회차 번호
   * @param collectedEn 파이프라인이 수집한 영어 제목
   * @param collectedKo 파이프라인이 수집한 한국어 제목
   * @param servingEn 사용자에게 보이는 영어 제목. 포인터가 비었거나 그 칸이 비었으면 {@code null}이며 둘을 같게 다룬다
   * @param servingKo 사용자에게 보이는 한국어 제목. 규칙은 영어 축과 같다
   * @param applyState 서버가 판정한 반영 상태 — 저장된 값이 아니라 두 표면을 맞춰 본 결과다
   */
  public record Episode(
      int episodeOrdinal,
      AnimeMetaTitleResult collectedEn,
      AnimeMetaTitleResult collectedKo,
      String servingEn,
      String servingKo,
      String applyState) {}
}
