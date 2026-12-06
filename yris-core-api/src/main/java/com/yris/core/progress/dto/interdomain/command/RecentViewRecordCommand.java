package com.yris.core.progress.dto.interdomain.command;

/**
 * 최근 조회 기록 입력 — <b>외부 API가 아니라 내부 훅</b>이다 (FR-7 · ARCH §5 내부 훅 · §6 D-7).
 *
 * <p>호출자는 가이드 콘텐츠 조회 도메인({@code guide} — FDH-116)이고, 조회가 <b>성공 응답으로 끝나는 시점</b>에 부른다(D-16 룰 ⑤ —
 * service → 타 도메인 service).
 *
 * <p><b>회차는 튜플이 아니라 해석 완료된 {@code episodeId}다</b>(§6 D-7 — 2026-07-30 정렬): 조회가 200으로 성립한 것 자체가 실존
 * 증명이라 피호출자가 재해석·재검증하지 않는다. 튜플을 받는 것은 외부 입력 계약(진행도 선언 {@code DeclareProgressCommand})뿐이다.
 *
 * <p>시각이 인자에 없는 것은 의도다: 기록 시각은 서버가 찍는다(ARCH §4 ④). 비로그인 사용자는 이 훅을 타지 않는다 — FE 로컬 어댑터가 같은 시점에 로컬을
 * 갱신하고(FR-10), 그래서 {@code userId}는 언제나 존재한다.
 */
public record RecentViewRecordCommand(Long userId, Long episodeId) {}
