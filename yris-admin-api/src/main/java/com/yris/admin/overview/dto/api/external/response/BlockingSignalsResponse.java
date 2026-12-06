package com.yris.admin.overview.dto.api.external.response;

/**
 * 차단 배너 — 생성 잡을 막고 있는 신호 2종의 건수.
 *
 * <p>둘 다 0이어도 200이다. 배너를 숨길지는 화면이 이 값으로 정한다 — 서버가 «신호 없음»을 빈 응답으로 표현하면 화면은 그것과 조회 실패를 구분할 수 없다.
 *
 * @param subtitleMappingUnresolvedCount 회차를 확정하지 못한 자막 파일 수
 * @param subtitleAbsenceUnconfirmedCount 부재 확인을 기다리는 회차 수
 */
public record BlockingSignalsResponse(
    long subtitleMappingUnresolvedCount, long subtitleAbsenceUnconfirmedCount) {}
