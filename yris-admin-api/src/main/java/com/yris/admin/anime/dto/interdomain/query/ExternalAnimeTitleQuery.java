package com.yris.admin.anime.dto.interdomain.query;

/**
 * 제목 불러오기 입력 — 고른 식별자 두 개를 <strong>받은 문자열 그대로</strong> 나른다.
 *
 * <p>정수 변환·형식 검증은 service의 일이다. 컨트롤러에서 숫자로 받으면 형식 위반을 Spring이 먼저 4xx로 처리하고, 계약이 정한 슬러그가 응답에 나오지
 * 않는다.
 *
 * @param anilistMediaId 화면이 고른 AniList 항목(시즌 오름차순 첫 항목). 안 보냈으면 {@code null}
 * @param tmdbSeriesId TMDB 시리즈. 안 보냈으면 {@code null}
 */
public record ExternalAnimeTitleQuery(String anilistMediaId, String tmdbSeriesId) {}
