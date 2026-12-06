package com.yris.admin.review.dto.interdomain.command;

import com.yris.admin.review.dto.interdomain.command.CorrectFactCommand.FactRef;

/**
 * 사실 목록 지우기 — 전부 검증 전 원문이다.
 *
 * @param animeId 작품
 * @param unit {@code item}·{@code fact}·{@code subject}
 * @param fact 지울 사실(대상 전체면 그 대상의 사실 하나)
 * @param itemPath 항목 단위만 — 원소 경로
 * @param itemDigest 항목 단위만 — 원소의 전체 지문
 * @param reason 사유(필수)
 * @param actorName 적재자 — 세션에서 온다
 */
public record RemoveFactCommand(
    long animeId,
    String unit,
    FactRef fact,
    String itemPath,
    String itemDigest,
    String reason,
    String actorName) {}
