package com.yris.admin.curation.dto.api.external.response;

import com.yris.admin.curation.dto.api.external.response.CurationSectionResponse.LocalizedText;

/**
 * 섹션에 담긴 작품 한 건.
 *
 * <p>작품 축 값(커버·장르·총 회차)이 함께 실리는 이유는 메인 미리보기가 실제 카드를 재현해야 하기 때문이다 — 항목만으로 카드가 서야 화면이 작품 조회를 따로 부르지
 * 않는다.
 *
 * @param animeId 작품 식별자
 * @param displayTitle 서버가 조립한 표시명 — 화면이 폴백 규칙을 다시 계산하지 않는다
 * @param coverUrl 완성 커버 URL. 저장 키나 base 설정이 없으면 null이고 화면은 대체 표지를 그린다
 * @param genreCode 장르 코드 — 없으면 null
 * @param totalEpisodes 총 회차 — 없으면 null
 * @param isOpened 거짓이면 「메인 미노출」 배지 — 메인에서 그 카드만 빠진다
 * @param displayOrder 섹션 안 순서(1부터)
 * @param recommendationReason 추천 이유 — 미저작 언어는 null
 */
public record CurationItemResponse(
    long animeId,
    String displayTitle,
    String coverUrl,
    String genreCode,
    Integer totalEpisodes,
    boolean isOpened,
    int displayOrder,
    LocalizedText recommendationReason) {}
