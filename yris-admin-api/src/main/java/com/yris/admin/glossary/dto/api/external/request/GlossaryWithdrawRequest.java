package com.yris.admin.glossary.dto.api.external.request;

/**
 * 등재를 물리는 요청 — 대상 등재는 경로가 지목한다.
 *
 * @param reason 철회 사유. <strong>필수</strong>다 — 되살리는 수단이 재등재뿐이라 왜 물렸는지가 그 판단의 유일한 근거로 남는다
 */
public record GlossaryWithdrawRequest(String reason) {}
