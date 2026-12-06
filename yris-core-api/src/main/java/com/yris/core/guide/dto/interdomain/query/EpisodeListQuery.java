package com.yris.core.guide.dto.interdomain.query;

/** 회차 목록 조회 입력 (SPEC-FDH-26-episode-dialog ED-d) — 무인증 공개라 사용자 식별자가 없다. */
public record EpisodeListQuery(long animeId, String lang) {}
