package com.yris.admin.publish.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 게시 축 한 벌 — 탭 진입 3콜 중 하나다(D-8).
 *
 * <p><strong>값이 없는 필드를 생략하지 않고 {@code null}로 싣는다.</strong> 화면의 스키마 검증이 «없을 수 있음»을 기다리므로, 키가 통째로 빠지면
 * «형태가 다르다»로 거절된다.
 *
 * @param meta 적재 상태
 * @param boundary 경계 축
 * @param episodeVisibility 그 경계 회차의 노출 상태. 회차가 0건이면 {@code null}
 * @param metrics 지표 3종 — <strong>양 언어 합산</strong>
 * @param rows 블록 표 — <strong>선택 언어</strong>
 * @param pendingItems 업로드 대상 — <strong>선택 언어</strong>
 * @param excludedIsolated 격리로 빠진 것 — 양 언어 합산
 */
public record PublishAxisResponse(
    Meta meta,
    Boundary boundary,
    String episodeVisibility,
    Metrics metrics,
    List<Row> rows,
    List<PendingItem> pendingItems,
    ExcludedIsolated excludedIsolated) {

  /**
   * 적재 상태.
   *
   * @param publishedAt 메타 게시 마지막 성공 시각. {@code null}이면 미적재이고 블록 게시가 막힌다
   * @param loadedEpisodeCount 적재된 회차 수
   */
  public record Meta(Instant publishedAt, long loadedEpisodeCount) {}

  /**
   * 경계 축.
   *
   * @param selected 지금 보고 있는 경계
   * @param max 적재된 최대 통산 회차 — 작품의 총 화수가 아니다
   * @param episodeId 그 경계 회차의 식별자 — 「이 회차 가리기」가 짚는 값
   */
  public record Boundary(Integer selected, Integer max, Long episodeId) {}

  /**
   * 지표 3종.
   *
   * @param generatedViews 그 경계의 활성 판 전 상태 — 표에 안 서는 상태와 격리분까지 센다
   * @param published 그중 게시 중인 수
   * @param pending 승격 대기 수
   */
  public record Metrics(long generatedViews, long published, long pending) {}

  /**
   * 블록 표 한 줄.
   *
   * @param blockType 블록 종류
   * @param status 뷰 상태
   * @param signalCount 격리를 뺀 위험 신호 개수
   * @param currentPublished 지금 나가 있는 판. 한 번도 안 나갔으면 {@code null}
   */
  public record Row(
      String blockType, String status, int signalCount, PublishedVersion currentPublished) {}

  /**
   * 지금 나가 있는 판.
   *
   * @param version 판 번호
   * @param publishedAt 그 판이 나간 시각
   */
  public record PublishedVersion(int version, Instant publishedAt) {}

  /**
   * 업로드 대상 한 줄.
   *
   * @param viewKey 콜론 4튜플
   * @param version 그 뷰의 활성 판 번호
   */
  public record PendingItem(String viewKey, int version) {}

  /**
   * 격리로 빠진 것.
   *
   * @param count 격리된 뷰 수 — 양 언어 합산
   * @param reasons 사유 코드. 사유가 없는 행은 목록에서 빠진다
   */
  public record ExcludedIsolated(long count, List<String> reasons) {}
}
