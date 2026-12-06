package com.yris.admin.review.dto.api.external.response;

/**
 * 명령 적재 결과 — 생성된 명령의 식별자.
 *
 * <p>생성 성공은 200에 식별자를 싣는 것이 규약이다. 화면은 이 값으로 그 명령을 추적하고, 소화 전이라면 이 값으로 취소한다.
 *
 * @param commandId 적재된 명령 식별자
 */
public record CommandEnqueueResponse(String commandId) {}
