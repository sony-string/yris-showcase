package com.yris.admin.publish.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 게시 축 한 벌 — 적재 상태·경계 축·표·지표·업로드 대상·회차 공개가 한 응답이다(D-8).
 *
 * <p><strong>언어 축이 셋으로 갈린다</strong>는 것이 이 결과의 핵심 성질이다. {@link #rows}·{@link #pendingItems}는 선택 언어지만
 * {@link #metrics}와 {@link #excludedIsolated}는 <strong>양 언어 합산</strong>이다 — 실행이 {@code ko}·{@code
 * en}을 함께 올리므로, 선택 언어로 좁히면 반대 언어만 격리된 뷰의 제외 사실이 화면에서 사라진다(FR-5 위반).
 *
 * @param meta 적재 상태 — 시각과 적재 회차 수
 * @param boundary 경계 축 — 선택·상한·그 회차의 식별자
 * @param episodeVisibility 그 경계 회차의 노출 상태. 회차 행이 없으면 {@code null}
 * @param metrics 지표 3종 — 양 언어 합산
 * @param rows 블록 표 — <strong>선택 언어</strong>, {@code approved}·{@code published} 두 상태만
 * @param pendingItems 업로드 대상 — <strong>선택 언어</strong>
 * @param excludedIsolated 격리로 빠진 것 — 양 언어 합산
 */
public record PublishAxisResult(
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
   * @param publishedAt 메타 게시 마지막 성공 시각. <strong>{@code null}이면 미적재</strong>이고 그것이 블록 게시 차단의 근거다
   * @param loadedEpisodeCount 적재된 회차 수 — {@code episode} 행에서 센 값이다(SD-13)
   */
  public record Meta(Instant publishedAt, long loadedEpisodeCount) {}

  /**
   * 경계 축.
   *
   * @param selected 지금 보고 있는 경계. 회차가 0건이면 {@code null}
   * @param max 적재된 최대 통산 회차 — {@code anime.total_episodes}가 아니다(FR-3)
   * @param episodeId 그 경계 회차의 식별자 — 「이 회차 가리기」가 짚는 값이다(FR-15)
   */
  public record Boundary(Integer selected, Integer max, Long episodeId) {}

  /**
   * 지표 3종 — <strong>모수가 서로 다르다</strong>(SD-9).
   *
   * @param generatedViews 그 경계의 활성 판 전 상태 — 표에 안 서는 {@code draft}·{@code validated}와 격리분까지 센다
   * @param published 그중 게시 중인 수
   * @param pending 승격 대기 수 — 격리·억제는 그 표면의 술어가 이미 뺐다
   */
  public record Metrics(long generatedViews, long published, long pending) {}

  /**
   * 블록 표 한 줄.
   *
   * @param blockType 블록 종류
   * @param status 뷰 상태 — {@code approved}·{@code published} 둘 중 하나다
   * @param signalCount 격리를 <strong>뺀</strong> 신호 5종 중 참인 개수. 격리는 셈이 아니라 배제라 여기 들지 않는다
   * @param currentPublished 지금 나가 있는 판. 한 번도 안 나갔으면 {@code null}
   */
  public record Row(
      String blockType, String status, int signalCount, PublishedVersion currentPublished) {}

  /**
   * 지금 나가 있는 판 — 판 축({@code version_published_at})이 가장 늦은 판이다(ARCH §6 D-2).
   *
   * @param version 그 판의 번호
   * @param publishedAt 그 판이 나간 시각
   */
  public record PublishedVersion(int version, Instant publishedAt) {}

  /**
   * 업로드 대상 한 줄.
   *
   * @param viewKey 콜론 4튜플 — 화면이 다시 파싱할 수 있는 정규 표기다
   * @param version 그 뷰의 활성 판 번호
   */
  public record PendingItem(String viewKey, int version) {}

  /**
   * 격리로 빠진 것 — <strong>양 언어 합산</strong>이다.
   *
   * @param count 격리된 뷰 수
   * @param reasons 사유 코드 distinct. 사유가 없는 행은 목록에서 빠진다
   */
  public record ExcludedIsolated(long count, List<String> reasons) {}
}
