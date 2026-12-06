package com.yris.cowatch.presence.repository;

/**
 * 마감이 지난 타이머 원소 하나.
 *
 * @param kind 종류
 * @param roomId 방
 * @param member 원소 이름
 * @param score 읽은 점수(epoch ms 정수 문자열) — 조건부 원소 연산에 그대로 넘긴다
 */
public record DueTimer(TimerKind kind, String roomId, String member, String score) {}
