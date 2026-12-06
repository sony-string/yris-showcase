package com.yris.core.curation.dto.interdomain.query;

import com.yris.core.curation.dto.interdomain.result.MainBootstrapResult;

/**
 * 메인 부트스트랩 조회 입력.
 *
 * <p>{@code authenticated}가 <strong>토큰 자체가 아니라 불리언</strong>인 이유: 이 엔드포인트는 optional 인증이라 service가
 * 알아야 하는 것은 "이어보기를 채울 수 있는가" 하나뿐이다. 토큰을 도메인 경계 너머로 흘리면 검증 책임의 소재가 흐려진다.
 *
 * @param lang 요청 언어({@code en|ko}) — 웹 경계에서 검증을 마친 값
 * @param authenticated 인증된 요청인가. 비로그인은 401이 아니라 빈 이어보기다.
 * @see MainBootstrapResult 두 배열이 항상 존재해야 하는 이유
 */
public record MainBootstrapQuery(String lang, boolean authenticated) {}
