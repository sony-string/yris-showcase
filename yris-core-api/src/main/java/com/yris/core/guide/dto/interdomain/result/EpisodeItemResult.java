package com.yris.core.guide.dto.interdomain.result;

/**
 * 회차 항목 — 제목은 요청 언어 해소 결과(없으면 null — FE는 번호만 표시, 케이스 #9). {@code absoluteNumber}는 저장 컬럼 값
 * 그대로다(SPEC-FDH-12-core-api — 목록 순서로 다시 세지 않는다). {@code episodeId}는 {@code episode.id}다
 * (SPEC-ext-chatbot-episode-id). {@code displayEpisodeNumber}는 사용자에게 적는 번호로, 조회 SQL이 시즌 시작 번호로 계산한다
 * (SPEC-FDH-371-api).
 */
public record EpisodeItemResult(
    int episodeNumber,
    String title,
    int absoluteNumber,
    long episodeId,
    int displayEpisodeNumber) {}
