package com.yris.admin.curation.dto.interdomain.command;

/**
 * 섹션 삭제 — 보관 상태만 지울 수 있다.
 *
 * @param sectionId 대상 섹션
 * @param actorName 삭제자 — 세션에서 온다
 */
public record DeleteSectionCommand(Long sectionId, String actorName) {}
