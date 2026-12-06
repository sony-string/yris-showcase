package com.yris.admin.auth.dto.interdomain.command;

/**
 * 로그인 시도.
 *
 * @param accountId 트림을 마친 로그인 ID — 웹 경계가 정규화해 넘긴다
 * @param password 입력 평문. 앞뒤 공백까지 그대로다 — 공백도 비밀번호의 일부라 손대지 않는다
 */
public record LoginCommand(String accountId, String password) {}
