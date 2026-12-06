package com.yris.admin.glossary.dto.api.external.request;

/**
 * 한국어 표기를 고치는 요청 — 대상 등재는 경로가 지목한다.
 *
 * <p>행위자 필드를 두지 않는다. 화면이 보내는 값이면 누구 이름이든 실릴 수 있어, 계약의 감사 열은 인증된 세션에서만 채운다.
 *
 * @param displayKo 확정할 한국어 표기. 비었거나 앞뒤 공백을 걷어 비면 거절한다
 */
public record GlossaryCorrectionRequest(String displayKo) {}
