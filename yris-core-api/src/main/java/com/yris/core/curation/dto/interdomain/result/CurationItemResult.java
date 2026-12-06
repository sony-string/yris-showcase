package com.yris.core.curation.dto.interdomain.result;

/**
 * 큐레이션 카드 한 장.
 *
 * <p>정렬 키 필드를 두지 않는다 — 정렬 소유자가 서버이고 응답 배열 순서가 곧 렌더 순서라, 순서 필드는 소비자가 0인 필드가 된다. 판별자({@code
 * layout}·{@code cardType})도 같은 이유로 없다: 큐레이션은 전 섹션 단일 레이아웃이라 내릴 변량이 0이다.
 *
 * @param animeId 카드 CTA가 이어받을 유일한 키
 * @param title 요청 언어로 해소된 작품명
 * @param coverAssetUrl 서버가 조립한 절대 URL
 * @param genreCode 코드값. 표시명은 FE i18n 리소스가 갖는다.
 * @param totalEpisodes 총 화수. "모름"은 {@code null}이고 0이 아니다.
 * @param recommendationReason 추천 이유. {@code null}이면 카드에서 그 행을 collapse한다.
 * @param hasViewableGuide 볼 수 있는 가이드가 있는가. 판정하지 못했으면 {@code true}로 둔다.
 */
public record CurationItemResult(
    long animeId,
    String title,
    String coverAssetUrl,
    String genreCode,
    Integer totalEpisodes,
    String recommendationReason,
    boolean hasViewableGuide) {}
