package com.yris.admin.overview.dto.api.external.response;

/**
 * 히어로 — 진입 직후 «어디까지 만들어졌고 방금 무슨 일이 있었나»를 한 줄로 답한다.
 *
 * <p>진행 구간을 배열로 내리지 않는다. 발주가 회차를 건너뛸 수 없어 진행분은 늘 1화부터 이어지는 한 구간이고, 끝 회차 하나면 표기가 결정된다.
 *
 * @param displayTitle 표시명 — 서버 조립식의 결과이며 비어 있지 않다
 * @param jobCount 실행 이력 건수
 * @param progressedThrough 1화부터 이 회차까지 만들어졌다. {@code null}이면 성공까지 간 이력이 없다
 * @param latestJob 최근 실행. {@code null}이면 실행 이력이 아예 없다
 */
public record AnimeProgressResponse(
    String displayTitle, int jobCount, Integer progressedThrough, LatestJob latestJob) {

  /**
   * 최근 실행 한 줄.
   *
   * @param jobType 잡 종류. 계약 어휘라 문자열이고, 표시 매핑은 화면 몫이다
   * @param status 잡 상태 — 배지 재료다
   * @param traceUrl 관측 도구로 바로 여는 완성 주소. 없으면 {@code null}이고 화면은 링크를 그리지 않는다
   */
  public record LatestJob(String jobType, String status, String traceUrl) {}
}
