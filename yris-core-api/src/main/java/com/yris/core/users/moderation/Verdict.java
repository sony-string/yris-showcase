package com.yris.core.users.moderation;

/**
 * 닉네임 판정 결과.
 *
 * <p>걸린 낱말과 후보를 들고 다니는 것은 <b>로그에 남기기 위해서</b>다 — 응답에는 싣지 않는다. 어떤 표기가 걸리는지 알려 주면 그것이 곧 우회 표기를 찾는 탐침이
 * 된다. 오탐 신고를 받았을 때 허용 낱말을 무엇으로 추가할지는 이 값들이 정한다. 금칙어에 걸렸든 예약어에 걸렸든 응답은 같다.
 *
 * @param rejected 차단이면 {@code true}
 * @param matchedWord 걸린 낱말 — 통과면 {@code null}
 * @param matchedList 걸린 낱말이 든 목록 — 금칙어({@link ForbiddenWordList})·예약어({@link ReservedWordList}).
 *     통과면 {@code null}
 * @param matchedCandidate 걸린 정규화 후보 — 통과면 {@code null}
 * @param viaKeyboardReading 걸린 후보가 원문이 아니라 자판 읽기({@link DubeolsikReader})에서 나왔으면 {@code true}. 로그만
 *     보고 {@code Tlqkf}가 왜 {@code 씨발}로 걸렸는지 알 수 있게 한다 — 오탐이면 읽기 규칙을 고칠지 허용 낱말을 더할지가 이 값으로 갈린다
 */
public record Verdict(
    boolean rejected,
    String matchedWord,
    MatchedList matchedList,
    String matchedCandidate,
    boolean viaKeyboardReading) {

  private static final Verdict PASSED = new Verdict(false, null, null, null, false);

  /** 걸린 낱말이 든 목록. */
  public enum MatchedList {
    /** 욕설·성적 노골 표현·모욕어 — {@code forbidden-words.txt}. */
    FORBIDDEN,
    /** 서비스 이름·운영 직함(사칭) — {@code reserved-words.txt}. */
    RESERVED
  }

  public static Verdict passed() {
    return PASSED;
  }

  /** 원문 후보가 금칙어에 걸린 차단. */
  public static Verdict rejected(String matchedWord, String matchedCandidate) {
    return rejected(MatchedList.FORBIDDEN, matchedWord, matchedCandidate, false);
  }

  /** 자판 읽기 후보가 금칙어에 걸린 차단. */
  public static Verdict rejectedByKeyboardReading(String matchedWord, String matchedCandidate) {
    return rejected(MatchedList.FORBIDDEN, matchedWord, matchedCandidate, true);
  }

  public static Verdict rejected(
      MatchedList matchedList,
      String matchedWord,
      String matchedCandidate,
      boolean viaKeyboardReading) {
    return new Verdict(true, matchedWord, matchedList, matchedCandidate, viaKeyboardReading);
  }
}
