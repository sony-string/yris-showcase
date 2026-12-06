package com.yris.admin.member.dto.interdomain.command;

/**
 * 「문제없음 확인」 요청 — 경로·본문 칸을 받은 그대로 나른다. 검사는 service 가 정한 순서(본문 → {@code uid} 표기)로 한다.
 *
 * <p>{@link #toString()}에 닉네임 값을 넣지 않는다 — 회원 관리는 닉네임을 로그에 남기지 않는다(LD-7).
 *
 * @param uid 경로의 회원 식별번호 원문
 * @param judgedNickname 화면이 본 점수 닉네임
 * @param actorName 확인한 어드민 — 세션에서 온 값. 본문의 같은 이름 키는 무시된다
 */
public record ConfirmNicknameReviewCommand(String uid, String judgedNickname, String actorName) {

  @Override
  public String toString() {
    return "ConfirmNicknameReviewCommand[actorName=%s]".formatted(actorName);
  }
}
