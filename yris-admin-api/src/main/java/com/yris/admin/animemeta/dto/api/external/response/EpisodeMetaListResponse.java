package com.yris.admin.animemeta.dto.api.external.response;

import java.util.List;

/**
 * 회차 제목 목록 — <strong>전량</strong>이다. 쪽 나누기 파라미터가 없다.
 *
 * <p>회차 1,000건 응답이 gzip 9.4 KB이고 역직렬화와 스키마 검증이 합쳐 1 ms 미만이라(실측) 어드민 3명이 쓰는 내부 도구에서 쪽 나누기를 서버에 둘 이유가
 * 없다. 화면의 기본 상태가 「처리 대상만」이라 서버가 나누면 쪽마다 보이는 행 수가 들쭉날쭉해지기도 한다.
 *
 * @param items 회차 전량 — 통산 회차 오름차순
 * @param totalCount 회차 수
 * @param pendingCount 반영이 끝나지 않은 회차 수
 */
public record EpisodeMetaListResponse(List<Episode> items, int totalCount, int pendingCount) {

  /**
   * 회차 한 줄.
   *
   * @param episodeOrdinal 통산 회차 번호
   * @param collected 파이프라인이 수집한 두 언어와 각각의 수집 방식
   * @param serving 사용자에게 보이는 두 언어
   * @param applyState 서버가 판정한 반영 상태 — 화면이 두 값을 비교해 만들지 않는다
   */
  public record Episode(
      int episodeOrdinal, CollectedTitles collected, ServingTitles serving, String applyState) {}

  /**
   * 수집값 두 언어.
   *
   * @param en 영어 제목과 수집 방식
   * @param ko 한국어 제목과 수집 방식
   */
  public record CollectedTitles(
      AnimeMetaSummaryResponse.Title en, AnimeMetaSummaryResponse.Title ko) {}

  /**
   * 서빙값 두 언어 — 수집 방식이 없다.
   *
   * <p>서빙 축에는 「누가 넣었는가」를 적을 자리가 없다. 그 사실이 사는 곳은 파이프라인이고, 서빙은 그 값이 실린 적재본이다.
   *
   * @param en 영어 제목. 비어 있으면 {@code null}이다
   * @param ko 한국어 제목
   */
  public record ServingTitles(String en, String ko) {}
}
