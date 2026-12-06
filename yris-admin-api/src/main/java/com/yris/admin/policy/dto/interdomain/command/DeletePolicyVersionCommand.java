package com.yris.admin.policy.dto.interdomain.command;

/**
 * 작성 중 버전 삭제 — 지우지 않고 닫는다(SD-9).
 *
 * @param slug 경로의 정책 슬러그
 * @param version 경로의 버전 번호
 */
public record DeletePolicyVersionCommand(String slug, int version) {}
