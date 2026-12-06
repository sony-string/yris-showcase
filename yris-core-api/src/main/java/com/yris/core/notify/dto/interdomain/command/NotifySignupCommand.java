package com.yris.core.notify.dto.interdomain.command;

/**
 * 알림 신청 입력 — FDH-26 유일의 상태변경 계약이라 이 도메인 첫 {@code Command}다.
 *
 * @param purpose 신청 목적. 컨트롤러가 서버 값({@code 'cowatch'})을 주입한다 — 요청 본문에서 오지 않는다.
 * @param email 신청 이메일 원문. 정규화 전 값이다 — 정규화는 서비스 소유라 이 계약은 원문을 나른다.
 */
public record NotifySignupCommand(String purpose, String email) {}
