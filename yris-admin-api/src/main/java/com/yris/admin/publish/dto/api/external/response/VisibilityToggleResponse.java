package com.yris.admin.publish.dto.api.external.response;

/**
 * 공개 토글의 결과 — 바뀐 축의 값 하나.
 *
 * <p>다른 축의 값을 함께 싣지 않는다. 실으면 «한 축을 바꿨는데 다른 축도 응답에 나왔다»가 되어 전파를 의심할 자리가 생긴다.
 *
 * @param status 반영된 노출 상태
 */
public record VisibilityToggleResponse(String status) {}
