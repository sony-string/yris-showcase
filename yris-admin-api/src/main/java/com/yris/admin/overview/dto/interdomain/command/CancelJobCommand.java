package com.yris.admin.overview.dto.interdomain.command;

/**
 * 실행 중 잡의 취소 요청.
 *
 * <p>식별자를 문자열로 받는다 — 형식 위반을 프레임워크가 먼저 4xx로 처리하면 그 응답의 오류 종류가 카탈로그 슬러그가 아니라 일반 형식 오류로 덮인다.
 *
 * <p><strong>사유는 선택이다.</strong> 잡 취소는 재실행으로 복구되는 운영 조작이라, 사유를 강요하면 급한 중단에 한 단계가 더 낀다.
 *
 * @param jobId 취소할 잡 — 검증 전 원문이다
 * @param reason 취소 사유(감사 전용). 러너는 이 값을 읽지 않는다
 * @param actorName 요청자 — 세션에서 온다. 본문으로 받으면 누구든 남의 이름으로 감사를 남길 수 있다
 */
public record CancelJobCommand(String jobId, String reason, String actorName) {}
