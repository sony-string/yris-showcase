package com.yris.admin.overview.dto.interdomain.result;

/**
 * 생성 잡을 막고 있는 신호 2종의 건수.
 *
 * <p>둘 다 0인 것도 정상 응답이다 — 배너를 숨길지는 화면이 이 값으로 정한다. 서버가 «신호 없음»을 빈 응답이나 오류로 표현하면 화면은 «막힌 게 없다»와 «조회에
 * 실패했다»를 구분할 수 없다.
 *
 * @param subtitleMappingUnresolvedCount 회차를 확정하지 못한 자막 파일 수 — 회차 축이 막힌다
 * @param subtitleAbsenceUnconfirmedCount 부재 확인을 기다리는 회차 수 — 확인 전에는 자막 없이 도는 경로로 넘어가지 못한다
 */
public record BlockingSignalsResult(
    long subtitleMappingUnresolvedCount, long subtitleAbsenceUnconfirmedCount) {}
