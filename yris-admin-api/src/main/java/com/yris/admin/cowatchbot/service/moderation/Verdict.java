package com.yris.admin.cowatchbot.service.moderation;

/**
 * 방제 판정 결과.
 *
 * <p>걸린 낱말과 후보를 들고 다니는 것은 <b>로그에 남기기 위해서</b>다 — 응답에는 싣지 않는다. 어떤 표기가 걸리는지 알려 주면 그것이 곧 우회 표기를 찾는 탐침이
 * 된다. 오탐 신고를 받았을 때 허용 낱말을 무엇으로 추가할지는 이 두 값이 정한다.
 *
 * @param rejected 차단이면 {@code true}
 * @param matchedWord 걸린 금칙어 — 통과면 {@code null}
 * @param matchedCandidate 걸린 정규화 후보 — 통과면 {@code null}
 */
public record Verdict(boolean rejected, String matchedWord, String matchedCandidate) {

  private static final Verdict PASSED = new Verdict(false, null, null);

  public static Verdict passed() {
    return PASSED;
  }

  public static Verdict rejected(String matchedWord, String matchedCandidate) {
    return new Verdict(true, matchedWord, matchedCandidate);
  }
}
