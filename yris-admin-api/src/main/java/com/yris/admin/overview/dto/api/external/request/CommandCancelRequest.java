package com.yris.admin.overview.dto.api.external.request;

/**
 * 미소화 명령 취소 요청 본문.
 *
 * <p>검증 애노테이션을 붙이지 않는 이유는 잡 취소와 같다 — 카탈로그 슬러그를 응답에 살리려면 선검증이 service 몫이어야 한다.
 *
 * <p>취소자 이름은 받지 않는다 — 세션에서 꺼낸다.
 *
 * @param reason 취소 사유. <strong>필수</strong>다 — 검수 판정을 되돌리는 조작이라 이유가 활동 기록에 남아야 한다
 */
public record CommandCancelRequest(String reason) {}
