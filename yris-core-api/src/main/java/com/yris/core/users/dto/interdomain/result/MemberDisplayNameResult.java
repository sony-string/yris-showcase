package com.yris.core.users.dto.interdomain.result;

/**
 * 같은 서버의 다른 도메인에 내주는 표시 이름 한 명분 — 닉네임과 0 채운 코드뿐이다.
 *
 * <p>코드를 0 채운 문자열로 내주는 것은 그 변환이 users 도메인 안 한 곳에만 있어야 하기 때문이다. 숫자로 내주면 호출하는 도메인이 제 나름대로 채우게 되고, 같은
 * 사용자의 코드가 화면마다 달라질 수 있다.
 *
 * @param userId 내부 계정 번호
 * @param nickname 지금 닉네임
 * @param nicknameCode 6자리로 0 채운 닉네임 코드(예: {@code 000123})
 */
public record MemberDisplayNameResult(long userId, String nickname, String nicknameCode) {}
