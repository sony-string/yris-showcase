package com.yris.admin.song.dto.interdomain.command;

/**
 * 곡 등재·교정·직접 등록 — <strong>즉시 반영</strong>이다(SD-11 곡 층).
 *
 * <p>계약이 (작품, 곡명) upsert라 등록 실패 항목 수정·기존 곡 교정·직접 등록이 전부 같은 호출이고, 대상 존재로 표면을 가르지 않는다.
 *
 * @param animeId 대상 작품
 * @param title 곡명 — 같은 곡명으로 다시 부르는 것이 교정이다
 * @param artist 가수. 없으면 빈 문자열로 계약에 넘긴다
 * @param kind 곡 종류({@code OP}·{@code ED}·{@code insert})
 * @param episodeRange 통산 회차 범위 문자열 — 형태의 최종 검증은 계약 SQL이다
 * @param actorName 등재·교정자 — 인증 컨텍스트에서 온다
 */
public record RegisterSongCommand(
    long animeId,
    String title,
    String artist,
    String kind,
    String episodeRange,
    String actorName) {}
