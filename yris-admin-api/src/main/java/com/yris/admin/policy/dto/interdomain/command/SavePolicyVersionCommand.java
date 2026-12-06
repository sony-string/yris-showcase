package com.yris.admin.policy.dto.interdomain.command;

/**
 * 작성 중 버전의 한·영 본문 저장 — 전체 교체(SD-6).
 *
 * @param slug 경로의 정책 슬러그
 * @param version 경로의 버전 번호
 * @param bodyKo 받은 그대로의 한국어 본문 — 빈 문자열 정리는 service 가 한다
 * @param bodyEn 받은 그대로의 영어 본문
 * @param actorName 세션의 어드민 이름
 */
public record SavePolicyVersionCommand(
    String slug, int version, String bodyKo, String bodyEn, String actorName) {}
