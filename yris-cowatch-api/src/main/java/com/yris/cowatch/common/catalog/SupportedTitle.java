package com.yris.cowatch.common.catalog;

import java.util.List;

/**
 * 같이보기 지원 작품 — 동기화 도메인이 자기 DB에서 읽어 준다(같이보기 공통 인터페이스 계약의 작품 조회 절).
 *
 * @param cowatchTitleId 같이보기 작품 ID
 * @param animeId 이은 우리 가이드 작품 ID. 잇지 않았으면 null — 가이드에 이을 때만 쓴다
 * @param title TMDB 작품명
 * @param coverAssetKey 목록용 포스터(16:9) S3 키. 없으면 null — 방 응답은 이 서버가 CDN 주소를 붙인 절대 주소를 싣는다
 * @param bannerAssetKey 메인 배너용 포스터(5:2) S3 키. 없으면 null이고 목록용 키로 채우지 않는다 — 배너 자리에 목록용 포스터를 대신 쓰는 것은
 *     방 응답이 주소를 붙일 때다
 * @param seasons 시즌 번호 순
 */
public record SupportedTitle(
    long cowatchTitleId,
    Long animeId,
    AnimeTitle title,
    String coverAssetKey,
    String bannerAssetKey,
    List<Season> seasons) {

  public SupportedTitle {
    seasons = List.copyOf(seasons);
  }
}
