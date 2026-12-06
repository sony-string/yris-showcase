package com.yris.admin.glossary.dto.api.external.request;

/**
 * 비인물 용어를 수기 사전에 올리는 요청 — 신규 등재와 교정이 같은 요청이다.
 *
 * <p>표면을 경로가 아니라 본문으로 받는 것은 그 값에 공백·구두점이 실려 경로 세그먼트에 맞지 않기 때문이다.
 *
 * @param surfaceEn 등재할 원 표면. 비었거나 앞뒤 공백을 걷어 비면 거절한다
 * @param displayKo 그 표면에 못 박을 한국어 표기. 같은 규칙으로 거절한다
 */
public record ManualTermRegisterRequest(String surfaceEn, String displayKo) {}
