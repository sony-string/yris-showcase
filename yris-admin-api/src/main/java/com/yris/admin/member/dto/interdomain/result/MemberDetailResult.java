package com.yris.admin.member.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 회원 상세 — SD-3 「보임」 칸만 담는다. 이름·생년월일·성별·국가는 읽지도 않는다.
 *
 * @param uid 회원 식별번호의 소문자 정식 표기
 * @param nicknameCode 0 채움 6자리
 * @param joinedAt 가입 시각
 * @param provider 로그인 수단 — {@code credential.provider} 그대로
 * @param email 현재 이메일({@code replaced_at IS NULL}인 행)
 * @param emailVerified 그 행의 인증 여부
 * @param nicknameChanges 닉네임 변경 기록 최근 100건, 최근 순. 없으면 빈 목록
 */
public record MemberDetailResult(
    String uid,
    String nickname,
    String nicknameCode,
    Instant joinedAt,
    String provider,
    String email,
    boolean emailVerified,
    List<NicknameChange> nicknameChanges) {

  public MemberDetailResult {
    nicknameChanges = List.copyOf(nicknameChanges);
  }

  /**
   * 변경 기록 한 줄 — 기록 행의 {@code detail}을 풀어 담는다.
   *
   * @param changedAt 기록 시각
   */
  public record NicknameChange(
      String actorName,
      Instant changedAt,
      String beforeNickname,
      String beforeNicknameCode,
      String afterNickname,
      String afterNicknameCode,
      String reason) {}
}
