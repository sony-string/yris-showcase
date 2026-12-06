package com.yris.core.users.dto.interdomain.result;

import java.util.UUID;

/**
 * 다른 서비스에 내주는 표시 이름 한 명분 — 닉네임과 코드뿐이다.
 *
 * <p>표시 조회의 {@link UserProfileResult}를 재사용하지 않는 것은 그쪽에 이메일이 있기 때문이다. 서비스 간 경로로 나가는 값은 화면이 방장 이름을
 * 그리는 데 필요한 것까지로 좁힌다 — 프로필 항목이나 이메일이 한 칸이라도 붙으면 호출하는 서비스가 그 값을 저장·노출할 수 있게 된다.
 *
 * @param uid 사용자 대외 식별자
 * @param nickname 닉네임
 * @param nicknameCode 저장된 숫자 그대로 — 0 채움은 응답을 만드는 자리에서 한다
 */
public record DisplayNameResult(UUID uid, String nickname, Long nicknameCode) {}
