package com.yris.core.curation.dto.api.external.response;

/**
 * 이어보기 한 건의 와이어 형태.
 *
 * <p>렌더는 다른 슬라이스(FDH-101) 소관이지만 <strong>계약은 이 슬라이스가 소유</strong>한다 — 이어보기가 별도 엔드포인트가 아니라 부트스트랩 응답의
 * 필드이기 때문이다.
 */
public record RecentGuideResponse(long animeId, String title, String coverAssetUrl) {}
