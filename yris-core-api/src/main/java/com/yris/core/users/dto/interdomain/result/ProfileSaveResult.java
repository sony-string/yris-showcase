package com.yris.core.users.dto.interdomain.result;

import com.yris.core.common.Gender;
import java.time.LocalDate;

/**
 * 프로필 일괄 수정 결과 — 저장된 프로필 5종 (ARCH-FDH-209 LD-6).
 *
 * <p>저장 트랜잭션 안에서 방금 교체한 엔티티로 만든다. 커밋 뒤 다시 읽으면 그 사이 다른 저장이 끼었을 때 응답이 방금 보낸 값이 아니게 된다.
 *
 * @param nicknameCode 저장된 숫자 그대로다. 0 채움은 응답을 만드는 자리에서 한다
 */
public record ProfileSaveResult(
    LocalDate birthDate, String nickname, Long nicknameCode, Gender gender, String countryCode) {}
