package com.yris.admin.song.dto.api.external.request;

/**
 * 곡 등재·교정·직접 등록 요청 — 계약이 (작품, 곡명) upsert라 셋이 같은 본문이다.
 *
 * <p>행위자 필드를 두지 않는다. 화면이 보내는 값이면 누구 이름이든 실릴 수 있어, 계약의 감사 열은 인증된 세션에서만 채운다.
 *
 * @param title 곡명. 비었거나 앞뒤 공백을 걷어 비면 거절한다 — 같은 곡명으로 다시 보내는 것이 교정이다
 * @param artist 가수. 선택이다 — 없으면 빈 문자열로 계약에 넘긴다(계약이 빈 값을 받는다)
 * @param kind 곡 종류 — {@code OP}·{@code ED}·{@code insert} 셋만 받는다
 * @param episodeRange 통산 회차 범위 문자열. 형태 검증은 계약 몫이라 서버는 비어 있음만 본다
 */
public record SongSaveRequest(String title, String artist, String kind, String episodeRange) {}
