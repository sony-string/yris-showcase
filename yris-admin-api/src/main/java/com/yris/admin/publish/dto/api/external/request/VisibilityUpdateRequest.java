package com.yris.admin.publish.dto.api.external.request;

/**
 * 공개 토글의 바디 — 값 하나다.
 *
 * <p>{@code @Valid} 애노테이션을 붙이지 않는다. 프레임워크가 만든 4xx는 전역 어드바이스가 {@code type}을 일괄로 덮어, 오류 카탈로그의 슬러그가
 * 응답에 나오지 않는다(ARCH-FDH-146 §5.1 경고) — 어휘 판정은 service가 진다.
 *
 * <p>대상을 바디에 싣지 않는다. 작품·회차는 경로가 지목하고, 바디에도 두면 두 자리가 갈릴 수 있는 자리가 생긴다.
 *
 * @param status 요청된 노출 상태 — {@code opened}·{@code closed} 둘 중 하나
 */
public record VisibilityUpdateRequest(String status) {}
