package com.yris.admin.anime.dto.api.external.response;

/**
 * 작품 헤더 응답 — 식별자와 제목 4축.
 *
 * <p>제목 축이 비어도 <strong>키를 생략하지 않는다</strong>. 소비자 스키마가 «문자열이거나 null»을 기다리므로, 키가 사라지면 그 스키마가 «형식이 다른
 * 응답»으로 읽고 조회 전체를 실패로 접는다.
 *
 * <p>여기 없는 값들이 이 계약의 경계다 — 미확보 여부는 {@code titleKo}가 {@code null}인 것과 같은 말이라 따로 싣지 않고, 유래는 검수 화면 몫,
 * 위키 진입점 해소 기록은 읽는 화면이 없다. 회차 축은 대표 행에서 정의상 항상 비어 있다.
 *
 * @param animeId 작품 식별자
 * @param titleKo 한국어 제목. 빈 문자열도 그대로 나간다 — 정규화는 이 계약의 일이 아니다
 * @param titleNative 원제
 * @param titleRomaji 로마자 제목
 * @param titleEnglish 영문 제목
 */
public record AnimeHeaderResponse(
    long animeId, String titleKo, String titleNative, String titleRomaji, String titleEnglish) {}
