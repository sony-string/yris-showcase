package com.yris.admin.member.dto.api.external.request;

/**
 * {@code POST /v1/members/{uid}/nickname-changes} 본문 — 형태 정본은 ARCH-FDH-294 §5. 검사는 service가 정한 순서로
 * 한다.
 *
 * <p>행위자 칸이 없는 것이 계약이다 — 행위자는 세션에서 온다. 본문에 {@code actorName}이 와도 모르는 키라 무시된다. {@link #toString()}에
 * 닉네임·사유 값을 넣지 않는다.
 *
 * @param nickname 새 닉네임 — 다듬지 않고 형식 검사 뒤 그대로 저장한다
 * @param reason 변경 사유 — 앞뒤 공백을 지운 뒤 1~200자
 * @param expectedNickname 상세에서 본 지금 닉네임(LD-3)
 * @param expectedNicknameCode 상세에서 본 지금 코드 — 0 채움 6자리 문자열
 */
public record MemberNicknameChangeRequest(
    String nickname, String reason, String expectedNickname, String expectedNicknameCode) {

  @Override
  public String toString() {
    return "MemberNicknameChangeRequest[expectedNicknameCode=%s]".formatted(expectedNicknameCode);
  }
}
