package com.yris.admin.glossary.dto.api.external.request;

/**
 * 수기 사전 등재를 물리는 요청.
 *
 * <p>표면은 <strong>목록 행의 값을 그대로</strong> 되돌려 보낸다. 사람이 다시 입력하면 계약이 못 찾는 값이 갈 수 있다.
 *
 * @param surfaceEn 물릴 등재의 원 표면. 비었거나 앞뒤 공백을 걷어 비면 거절한다
 * @param reason 철회 사유. <strong>선택</strong>이다
 */
public record ManualTermWithdrawRequest(String surfaceEn, String reason) {}
