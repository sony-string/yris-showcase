package com.yris.admin.publish.dto.interdomain.result;

/**
 * 공개 토글의 결과 — 바뀐 축의 값 하나.
 *
 * <p>다른 축의 값을 함께 싣지 않는다. 실으면 «한 축을 바꿨는데 다른 축도 응답에 나왔다»가 되어 전파를 의심할 자리가 생기고, 화면은 어차피 두 축을 각각 다시
 * 읽는다(재조회 지도 — ARCH §5.1).
 *
 * @param status 반영된 노출 상태. 같은 값으로 다시 불러도 같은 값이 나온다(멱등)
 */
public record VisibilityToggleResult(String status) {}
