package com.yris.admin.overview.dto.interdomain.result;

/**
 * 개요 히어로 한 줄.
 *
 * <p>실행 이력이 없는 작품도 정상 상태다 — 그때 이력 건수는 0이고 진행 축과 최근 실행은 비어 있으며, 표시명만 선다. «없음»을 0이나 빈 문자열로 접지 않는 것은
 * «한 번도 안 돌린 작품»과 «돌렸는데 아무것도 못 만든 작품»을 화면이 갈라 그려야 하기 때문이다.
 *
 * @param displayTitle 표시명 — 서버 조립식의 결과이며 비어 있지 않다
 * @param jobCount 실행 이력 건수
 * @param progressedThrough 1화부터 이 회차까지 만들어졌다. {@code null}이면 성공까지 간 실효 이력이 없다
 * @param latestJob 최근 실행. {@code null}이면 실행 이력이 아예 없다
 */
public record AnimeProgressResult(
    String displayTitle, int jobCount, Integer progressedThrough, LatestJob latestJob) {

  /**
   * 최근 실행 한 줄 — 진입 직후 «방금 무슨 일이 있었나»를 답한다.
   *
   * @param jobType 잡 종류. 계약 어휘라 문자열로 나른다
   * @param status 잡 상태. 배지 매핑은 화면 몫이다
   * @param traceUrl 관측 도구로 바로 여는 완성 주소. 트레이스가 없거나 이 배포에 관측 도구가 없으면 {@code null}이다
   */
  public record LatestJob(String jobType, String status, String traceUrl) {}
}
