package com.yris.admin.cowatch.dto.interdomain.command;

/**
 * 쿠팡플레이 작품 떼기(cowatch-extension#66).
 *
 * @param coupangPlayTitleId 경로 원문 — 형식은 service가 본다
 */
public record DetachCoupangPlayTitleCommand(
    long cowatchTitleId, String coupangPlayTitleId, String actorName) {}
