package com.yris.core.users.dto.interdomain.result;

import com.yris.core.common.AuthProvider;
import com.yris.core.common.Gender;
import java.time.LocalDate;

/**
 * 프로필 일괄 조회 결과 — 계정 정보 3종과 프로필 5종 (ARCH-FDH-209 §4 조회 원천).
 *
 * @param account 로그인 계정 정보 — 이 화면이 바꾸지 못하는 값이다
 * @param nicknameCode 저장된 숫자 그대로다. 0 채움은 응답을 만드는 자리에서 한다
 */
public record ProfileDetailResult(
    Account account,
    LocalDate birthDate,
    String nickname,
    Long nicknameCode,
    Gender gender,
    String countryCode) {

  /**
   * 계정 정보 3종.
   *
   * @param name {@code users.name} — OAuth가 준 이름
   * @param email 그 계정의 현재 이메일 행({@code replaced_at IS NULL})
   * @param provider 자격 증명의 로그인 수단
   */
  public record Account(String name, String email, AuthProvider provider) {}
}
