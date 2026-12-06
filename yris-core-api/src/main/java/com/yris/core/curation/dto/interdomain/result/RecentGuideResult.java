package com.yris.core.curation.dto.interdomain.result;

/**
 * 이어보기 한 건.
 *
 * <p>계약(부트스트랩 응답 필드)은 이 슬라이스가 소유하지만 <strong>원천 이력 테이블·보존기간은 FDH-28 소유</strong>다.
 *
 * <p>TODO: 그 이력 스키마가 도착하기 전까지 이 record는 형태만 서 있고 값이 채워지지 않는다.
 *
 * @param animeId 이어보기 CTA가 이어받을 유일한 키
 * @param title 요청 언어로 해소된 작품명
 * @param coverAssetUrl 서버가 조립한 절대 URL
 */
public record RecentGuideResult(long animeId, String title, String coverAssetUrl) {}
