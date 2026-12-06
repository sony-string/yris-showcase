package com.yris.core.users.dto.interdomain.command;

import com.yris.core.common.Language;

/**
 * 비회원 신원 발급 입력 — 저장하지 않으므로 이름의 언어 하나뿐이다.
 *
 * @param nicknameLanguage 발급 이름의 언어. {@code null}이면 영어다(가입과 같은 규칙)
 */
public record IssueGuestIdentityCommand(Language nicknameLanguage) {}
