package com.yris.admin.animemeta.dto.api.external.request;

/**
 * 소스 항목이 어느 통산 회차인지 확정하는 요청.
 *
 * <p>소스측 키는 경로가, 소스 어댑터 이름은 바디가 나른다 — 목록 행이 준 두 값을 그대로 되돌려받는 형태다. 확정 대상은 (작품, 소스, 소스측 키) 세 값이고 경로가
 * 그중 둘을 담기에는 소스 이름이 경로 세그먼트로 쓰기에 자유롭다.
 *
 * @param source 소스 어댑터 이름. 공백만이면 거절한다
 * @param episodeOrdinal 이 항목이 해당하는 통산 회차. 1 이상의 정수여야 한다
 */
public record SourceMappingConfirmRequest(String source, Integer episodeOrdinal) {}
