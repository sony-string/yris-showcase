package com.yris.admin.anime.dto.interdomain.result;

/**
 * 작품 헤더 한 줄 — 식별자와 제목 4축.
 *
 * <p><strong>제목을 조립하지 않는다.</strong> 어드민 공용 표시명은 «한국어 → 로마자 → 영문 → 원제 → 식별자» 순으로 처음 확보된 값을 고르지만, 헤더는
 * 그 폴백을 쓰지 않는다 — 탭바가 로마자를 한국어 제목 자리에 보여 주면 «한국어 제목이 확보됐다»는 신호가 거짓이 되고, 교정이 필요한 작품이 끝난 작품처럼 보인다. 그래서
 * 네 축이 각자의 자리로 실리고, 값이 없을 때 무엇을 그리는지는 화면이 정한다.
 *
 * <p>제목 축이 전부 nullable인 것은 대표 행이 <strong>작품 축과 회차 축의 합집합</strong>에서 나오기 때문이다 — 회차만 수집된 작품은 대표 행이 서
 * 있는데도 제목이 하나도 없다. «행이 없다»(404)와 «제목이 없다»가 다른 상태인 근거가 이것이다.
 *
 * @param animeId 작품 식별자
 * @param titleKo 한국어 제목. {@code null}이면 아직 확보되지 않았다는 뜻 그 자체다
 * @param titleNative 원제
 * @param titleRomaji 로마자 제목
 * @param titleEnglish 영문 제목
 */
public record AnimeHeaderResult(
    long animeId, String titleKo, String titleNative, String titleRomaji, String titleEnglish) {}
