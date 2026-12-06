package com.yris.admin.auth.dto.interdomain.result;

/**
 * 대조를 통과한 계정.
 *
 * <p>비밀번호도 해시도 담지 않는다 — 검증이 끝난 뒤 밖으로 나가야 할 사실은 "누구인가" 하나뿐이다.
 *
 * @param accountId 계정 표에 실재하던 행의 ID
 */
public record LoginResult(String accountId) {}
