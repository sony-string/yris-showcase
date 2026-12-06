package com.yris.admin.publish.dto.interdomain.command;

/**
 * 작품 공개 토글 — 작품 축 한 값만 바꾼다.
 *
 * <p>{@code status}를 문자열로 나른다. 어휘 대조를 enum 바인딩에 맡기면 Spring 기본 4xx가 되어 오류 카탈로그의 슬러그가 응답에 나오지
 * 않는다(SPEC §3.1 3항).
 *
 * @param animeId 대상 작품
 * @param status 요청된 노출 상태 — {@code opened}·{@code closed} 둘 중 하나여야 한다
 */
public record UpdateAnimeVisibilityCommand(long animeId, String status) {}
