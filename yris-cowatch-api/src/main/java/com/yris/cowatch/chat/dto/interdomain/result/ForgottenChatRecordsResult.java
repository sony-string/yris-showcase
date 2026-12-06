package com.yris.cowatch.chat.dto.interdomain.result;

/**
 * 채팅 기록 지우기 결과.
 *
 * @param reportersAnonymized 그 사용자들이 낸 신고 행 — 신고한 사람 칸을 익명 번호로 바꿨다
 * @param reportedAnonymized 그 사용자들이 신고당한 행 — 신고당한 사람 칸을 익명 번호로 바꿨다
 * @param settingsDeleted 클린챗 설정 행
 */
public record ForgottenChatRecordsResult(
    int reportersAnonymized, int reportedAnonymized, int settingsDeleted) {}
