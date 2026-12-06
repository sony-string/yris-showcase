package com.yris.admin.overview.dto.api.external.request;

/**
 * 잡 취소 요청 본문.
 *
 * <p><strong>검증 애노테이션을 붙이지 않는다.</strong> 애노테이션이 만든 실패는 프레임워크의 4xx 경로로 나가고, 그 응답의 오류 종류가 카탈로그 슬러그가
 * 아니라 일반 형식 오류로 덮인다 — 화면은 슬러그로 문구를 고르므로 그 순간 사유 표시가 사라진다.
 *
 * <p>요청자 이름은 받지 않는다 — 세션에서 꺼낸다. 본문으로 받으면 누구든 남의 이름으로 감사를 남길 수 있다.
 *
 * @param reason 취소 사유(선택). 감사 전용이며 러너는 읽지 않는다
 */
public record JobCancelRequest(String reason) {}
