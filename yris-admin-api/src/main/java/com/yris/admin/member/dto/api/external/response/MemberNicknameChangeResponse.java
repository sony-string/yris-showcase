package com.yris.admin.member.dto.api.external.response;

/**
 * 닉네임 변경 응답 — 키 둘이 전부다. 화면은 이것을 보이지 않고 상세를 다시 받는다(낙관적 표시 없음).
 *
 * @param nicknameCode 새로 발급한 코드 — 0 채움 6자리 문자열
 */
public record MemberNicknameChangeResponse(String nickname, String nicknameCode) {}
