package com.yris.admin.member.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 회원 상세 — 최상위 키 여덟이 전부다(ARCH-FDH-294 §5, SD-3 「보임」 칸).
 *
 * @param provider {@code credential.provider} 그대로
 * @param email 현재 이메일 — {@code null}이 아니다
 * @param nicknameChanges 최근 순 최대 100건, 없으면 빈 배열
 */
public record MemberDetailResponse(
    String uid,
    String nickname,
    String nicknameCode,
    Instant joinedAt,
    String provider,
    String email,
    boolean emailVerified,
    List<NicknameChange> nicknameChanges) {

  /** 변경 기록 한 줄 — 키 일곱. 코드는 0 채움 6자리 문자열이다. */
  public record NicknameChange(
      String actorName,
      Instant changedAt,
      String beforeNickname,
      String beforeNicknameCode,
      String afterNickname,
      String afterNicknameCode,
      String reason) {}
}
