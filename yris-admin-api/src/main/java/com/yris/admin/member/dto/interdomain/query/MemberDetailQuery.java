package com.yris.admin.member.dto.interdomain.query;

/**
 * 회원 상세 요청 — 부를 때마다 열람 기록 1행을 남기므로 행위자를 함께 나른다(LD-8).
 *
 * @param uid 경로의 회원 식별번호 원문 — 정식 표기 판정은 service가 한다
 * @param actorName 열람한 어드민 — 세션에서 온 값
 */
public record MemberDetailQuery(String uid, String actorName) {}
