package com.yris.admin.anime.dto.interdomain.result;

/**
 * 등록·갱신의 service 반환.
 *
 * <p>{@code registrationPersisted = false}가 나오는 경로는 <strong>등록 하나뿐</strong>이다 — 그때만 core가 이미 커밋돼 있어
 * 되돌릴 것이 없다. 갱신은 core를 건드리지 않으므로 계약 호출이 실패하면 값이 아니라 {@code 502}로 나간다(SPEC §2 FR-6).
 */
public record AnimeRegistrationResult(Long animeId, boolean registrationPersisted) {}
