package com.yris.admin.member.dto.interdomain.result;

/**
 * 닉네임 변경 결과 — 저장된 닉네임과 새로 발급한 코드.
 *
 * @param nicknameCode 0 채움 6자리
 */
public record MemberNicknameChangeResult(String nickname, String nicknameCode) {

  @Override
  public String toString() {
    return "MemberNicknameChangeResult[nicknameCode=%s]".formatted(nicknameCode);
  }
}
