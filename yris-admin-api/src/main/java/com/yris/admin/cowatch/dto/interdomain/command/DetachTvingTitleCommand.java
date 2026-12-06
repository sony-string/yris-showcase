package com.yris.admin.cowatch.dto.interdomain.command;

/**
 * TVING 작품 떼기(T8).
 *
 * @param tvingTitleId 경로 원문 — 형식은 service가 본다
 */
public record DetachTvingTitleCommand(long cowatchTitleId, String tvingTitleId, String actorName) {}
