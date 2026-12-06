package com.yris.admin.cowatch.dto.api.external.response;

import java.util.Map;

/**
 * TVING 웹 공개 설정 {@code {apiKey, fixedParams}}(T1, SPEC-FDH-409-admin §3.3).
 *
 * @param fixedParams 설정 맵 그대로 — 빈 맵일 수 있다
 */
public record TvingConfigResponse(String apiKey, Map<String, String> fixedParams) {}
