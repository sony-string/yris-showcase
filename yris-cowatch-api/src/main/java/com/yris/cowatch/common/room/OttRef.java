package com.yris.cowatch.common.room;

/**
 * OTT 이동 정보 — 방 OTT 기준이다(SPEC-FDH-409-cowatch-api §3.7).
 *
 * @param provider 방 OTT 이름({@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}) — 글자 그대로
 * @param videoId 그 OTT 영상 코드. 링크가 없으면 null
 * @param url 영상 주소. 링크가 없으면 null
 * @param urlStatus {@code OK}·{@code MISSING}
 */
public record OttRef(String provider, String videoId, String url, String urlStatus) {}
