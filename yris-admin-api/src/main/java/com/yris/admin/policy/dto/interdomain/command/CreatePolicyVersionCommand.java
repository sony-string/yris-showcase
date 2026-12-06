package com.yris.admin.policy.dto.interdomain.command;

/**
 * 「새 버전」 — 번호는 서버가 정한다(FR-4).
 *
 * @param slug 경로의 정책 슬러그 — 어휘 판정은 service 가 한다
 * @param actorName 세션의 어드민 이름
 */
public record CreatePolicyVersionCommand(String slug, String actorName) {}
