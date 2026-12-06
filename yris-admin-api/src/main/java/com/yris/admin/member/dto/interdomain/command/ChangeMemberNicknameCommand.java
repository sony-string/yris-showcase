package com.yris.admin.member.dto.interdomain.command;

/**
 * 닉네임 변경 요청 — 본문 칸을 받은 그대로 나른다. 검사는 service가 정한 순서로 한다(SPEC §3.3).
 *
 * <p>{@link #toString()}에 닉네임·사유 값을 넣지 않는다 — 회원 관리는 닉네임·사유를 로그에 남기지 않는다(SPEC §2 로그).
 *
 * @param uid 경로의 회원 식별번호 원문
 * @param nickname 새 닉네임 — 다듬지 않는다
 * @param reason 변경 사유 원문
 * @param expectedNickname 화면이 본 지금 닉네임(LD-3)
 * @param expectedNicknameCode 화면이 본 지금 코드 — 0 채움 6자리 문자열
 * @param actorName 변경한 어드민 — 세션에서 온 값. 본문의 같은 이름 키는 무시된다
 */
public record ChangeMemberNicknameCommand(
    String uid,
    String nickname,
    String reason,
    String expectedNickname,
    String expectedNicknameCode,
    String actorName) {

  @Override
  public String toString() {
    return "ChangeMemberNicknameCommand[expectedNicknameCode=%s, actorName=%s]"
        .formatted(expectedNicknameCode, actorName);
  }
}
