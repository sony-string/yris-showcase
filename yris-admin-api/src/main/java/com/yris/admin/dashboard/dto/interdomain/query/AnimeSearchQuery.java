package com.yris.admin.dashboard.dto.interdomain.query;

/**
 * 작품 검색 입력 — 받은 검색어 그대로다.
 *
 * <p>트림·상한 판정을 여기서 하지 않는다. 검증 값을 입력 타입에 담으면 «검증되지 않은 입력»을 표현할 수 없어, 그 판정이 어디서 일어나는지가 흐려진다 — 판정은
 * service의 일이다.
 *
 * @param text 검색어. {@code null}이면 파라미터 자체가 오지 않은 것이고, 빈 검색어와 같은 거절로 접힌다
 */
public record AnimeSearchQuery(String text) {}
