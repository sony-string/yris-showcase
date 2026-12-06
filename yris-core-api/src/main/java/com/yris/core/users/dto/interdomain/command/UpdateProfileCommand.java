package com.yris.core.users.dto.interdomain.command;

import com.yris.core.common.Gender;

/**
 * 프로필 일괄 수정 입력 — {@code PUT /v1/users/me/profile}.
 *
 * <p><b>전체 교체</b>다(부분 수정 아님·멱등). 세 항목 모두 필수라 null이 올 수 없다 — 웹 경계가 400으로 끊는다(ARCH-FDH-209 LD-7).
 *
 * <p>생년월일·표시 언어·닉네임 코드를 받지 않는다. 생년월일은 수정 경로 자체가 없고, 표시 언어는 브라우저 로컬 전용이며, 코드는 서버 발급 전용이라 요청에 담기면 무시가
 * 아니라 <b>수신 자체를 하지 않는</b> 것이 계약이다.
 */
public record UpdateProfileCommand(
    Long userId, String nickname, Gender gender, String countryCode) {}
