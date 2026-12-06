package com.yris.admin.member.dto.api.external.request;

/**
 * {@code POST /v1/nickname-reviews/{uid}/confirm} 본문 — 검사는 service 가 한다.
 *
 * <p>행위자 칸이 없는 것이 계약이다 — 행위자는 세션에서 온다. 모르는 키는 무시한다. {@link #toString()}에 닉네임 값을 넣지 않는다(회원 관리 LD-7).
 *
 * @param judgedNickname 화면이 본 점수 닉네임 — 판정 행의 {@code nickname}과 글자 단위로 비교한다
 */
public record NicknameReviewConfirmRequest(String judgedNickname) {

  @Override
  public String toString() {
    return "NicknameReviewConfirmRequest[judgedNickname=%s]"
        .formatted(judgedNickname == null ? "null" : "(set)");
  }
}
