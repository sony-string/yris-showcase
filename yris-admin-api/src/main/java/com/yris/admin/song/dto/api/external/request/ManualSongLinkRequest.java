package com.yris.admin.song.dto.api.external.request;

/**
 * 수기 URL 등록 요청 — 대상 자리(곡×플랫폼)는 경로가 지목한다.
 *
 * @param url 사람이 찾은 재생 페이지 주소. 허용 호스트({@code youtube.com}·{@code youtu.be}·{@code
 *     open.spotify.com}과 각 {@code www.} 변형)와 플랫폼 일치를 서버가 검증한다 — 계약은 url 존재만 검사한다
 */
public record ManualSongLinkRequest(String url) {}
