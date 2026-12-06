package com.yris.admin.crossdb.cowatch.entity;

/**
 * OTT 작품을 찾은 방법 — 넷플릭스는 어드민이 보낸 값({@code WIKIDATA}·{@code MANUAL}), TVING은 검색({@code SEARCH})이고 영화만
 * 링크 직접 넣기가 만든 {@code MANUAL}이다(FDH-409 SD-40). 쿠팡플레이는 늘 어드민이 작품 주소·UUID를 붙여 넣는다({@code MANUAL}, 검색
 * 없음).
 */
public enum FoundBy {
  WIKIDATA,
  MANUAL,
  SEARCH
}
