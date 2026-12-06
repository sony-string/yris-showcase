package com.yris.admin.policy.dto.interdomain.command;

/**
 * 「지금 시행」(FR-7, LD-2).
 *
 * @param slug 경로의 정책 슬러그
 * @param version 경로의 버전 번호
 * @param actorName 세션의 어드민 이름
 */
public record PublishPolicyVersionCommand(String slug, int version, String actorName) {}
