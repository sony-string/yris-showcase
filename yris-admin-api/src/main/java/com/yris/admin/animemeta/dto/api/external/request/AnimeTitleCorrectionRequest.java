package com.yris.admin.animemeta.dto.api.external.request;

/**
 * 작품 한국어 제목 교정 요청.
 *
 * <p>수행자를 받지 않는다 — 그 값은 인증된 세션에서만 온다. 바디로 받으면 누구든 남의 이름으로 감사를 남길 수 있고, 그 이름이 계약의 감사 열에 그대로 앉는다.
 *
 * @param value 넣을 제목. 앞뒤 공백을 걷은 뒤에도 비면 거절한다 — 빈 값으로 제목을 지우는 경로를 열지 않는다
 */
public record AnimeTitleCorrectionRequest(String value) {}
