package com.yris.core.progress.dto.interdomain.command;

/**
 * 진행도 선언 입력 — {@code PUT /v1/users/me/progress/{animeId}} (FR-5).
 *
 * <p>시각을 받지 않는다: 선언 시각은 서버가 찍는다(§5 — 클라이언트 시각이 들어오는 경로는 동기화 병합뿐이다).
 */
public record DeclareProgressCommand(Long userId, Long animeId, int season, int episode) {}
