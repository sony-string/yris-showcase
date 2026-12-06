package com.yris.admin.animemeta.dto.interdomain.command;

/**
 * 작품 한국어 제목 교정 — 파이프라인과 서빙 <strong>양쪽</strong>에 쓴다.
 *
 * <p>수행자 이름을 요청 바디가 아니라 인증된 세션에서 꺼내 여기 싣는다. 화면이 보내는 값이면 누구 이름이든 실리고, 그 이름이 계약의 감사 열에 그대로 남는다.
 *
 * @param animeId 대상 작품
 * @param value 넣을 제목. 앞뒤 공백을 걷은 뒤에도 비면 계약을 부르기 전에 거절한다
 * @param actorName 교정자 — 인증 컨텍스트에서 온다
 */
public record CorrectAnimeTitleCommand(long animeId, String value, String actorName) {}
