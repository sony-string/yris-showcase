package com.yris.admin.policy.dto.api.external.request;

/**
 * 작성 중 버전 저장 본문 — 한·영 함께, 전체 교체(SD-6).
 *
 * <p>키가 없으면 null 과 같다. 빈 문자열은 service 가 null 로 바꾸고 그 밖의 값은 공백까지 그대로 둔다. 길이 상한은 없다(SPEC §3.1).
 *
 * @param bodyKo 한국어 본문
 * @param bodyEn 영어 본문
 */
public record PolicyBodyRequest(String bodyKo, String bodyEn) {}
