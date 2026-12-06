package com.yris.core.anime.dto.interdomain.result;

import java.util.List;

/**
 * 공개 작품 목록에 나가는 작품의 id — 목록과 같은 작품 집합이다. 순서는 한국어 제목 가나다순 → id이고, 목록 화면의 묶음(강조·가이드 준비 중)은 반영하지 않는다.
 *
 * <p>표시 제목·커버·최근 조회를 싣지 않는다. 화면에 그리지 않고 작품 집합만 필요한 호출부(검색엔진용 주소 목록)가 표시 제목 결측 같은 화면 쪽 실패에 묶이지 않게
 * 하려는 것이다.
 */
public record PublishedAnimeIdsResult(List<Long> animeIds) {}
