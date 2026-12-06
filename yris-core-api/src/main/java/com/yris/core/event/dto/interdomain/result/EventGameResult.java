package com.yris.core.event.dto.interdomain.result;

/**
 * 이벤트 댓글을 쓴 화면의 게임 결과 — 쓰기 입력이자 댓글 한 건에 실려 나가는 값이다.
 *
 * <p>게임 이름과 결과 코드의 뜻은 이벤트 화면이 정하고 읽는다. 서버는 형식만 보고 뜻을 읽지 않는다 — 이벤트가 늘어도 서버를 고치지 않게.
 *
 * @param game 게임 이름 — 영문 소문자로 시작하는 소문자·숫자·하이픈 1~16자(예: {@code exam})
 * @param code 결과 코드 — 영문·숫자·점·하이픈 1~64자(예: {@code hero-rank}의 {@code exam}은 총점×10, {@code 823})
 */
public record EventGameResult(String game, String code) {}
