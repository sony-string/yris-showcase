package com.yris.admin.audit.dto.interdomain.query;

/**
 * 감사 로그 한 페이지 — 대상 종류는 필수, 대상 ID·동사는 거르기.
 *
 * @param targetType 대상 종류 — 이 값의 줄만 나간다(다른 도메인 줄이 섞이지 않는다)
 * @param targetId 대상 식별자 거르기. null이면 전체
 * @param action 동사 거르기. null이면 전체
 * @param page 1부터
 * @param size 1 이상
 */
public record AuditLogPageQuery(
    String targetType, Long targetId, String action, int page, int size) {}
