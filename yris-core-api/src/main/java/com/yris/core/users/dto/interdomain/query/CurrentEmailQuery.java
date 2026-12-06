package com.yris.core.users.dto.interdomain.query;

/** 계정의 현재 이메일 행 조회 입력 — 회원 문의가 회신처로 가리킬 행을 찾는다. */
public record CurrentEmailQuery(Long userId) {}
