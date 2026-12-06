package com.yris.admin.blocklayout.dto.interdomain.result;

import java.util.List;

/**
 * 어드민 회차 목록 한 페이지.
 *
 * <p>페이지 번호를 결과에 싣는 것은 <strong>번호 점프</strong> 때문이다. 통산 회차 번호로 이동하면 서버가 그 회차가 든 페이지를 스스로 고르므로, 화면이
 * 요청에 실은 페이지 번호와 실제로 내려간 페이지가 달라진다.
 *
 * @param items 이 페이지의 행. 범위 밖 페이지면 비어 있고 그것도 정상 응답이다
 * @param page 실제로 내려간 페이지 번호(1부터)
 * @param size 한 페이지에 담기는 행 수
 * @param totalCount 페이지와 무관한 전체 건수
 */
public record AdminEpisodePageResult(List<Row> items, int page, int size, long totalCount) {

  /**
   * 회차 한 줄.
   *
   * @param episodeId 회차 식별자
   * @param absoluteNumber 작품 통산 회차 번호
   * @param seasonNumber 시즌 번호
   * @param episodeNumber 시즌 내 회차 번호
   * @param title 회차 제목(한국어). {@code null}일 수 있다
   * @param overridden 그 회차만의 구성이 지금 사용자에게 나가고 있는가
   * @param publishStatus 그 회차의 노출 상태 — 게시본 존재와 <strong>다른 축</strong>이다(FDH-183이 더한 칸)
   */
  public record Row(
      long episodeId,
      int absoluteNumber,
      int seasonNumber,
      int episodeNumber,
      String title,
      boolean overridden,
      String publishStatus) {}
}
