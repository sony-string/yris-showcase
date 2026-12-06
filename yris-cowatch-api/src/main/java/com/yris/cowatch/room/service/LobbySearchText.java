package com.yris.cowatch.room.service;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 로비 검색 정규화 — 검색어와 방제·작품명에 같은 규칙을 건다: 앞뒤 공백 걷기 → NFC → 소문자 → 모든 공백 제거, 그리고 부분 문자열 포함.
 *
 * <p>공백 판정은 어디서나 {@code Character.isWhitespace || Character.isSpaceChar}다 — 줄 바꿈 없는 공백(U+00A0)·전각
 * 공백(U+3000)도 공백이다. {@link String#strip()}은 U+00A0을 걷지 못해 쓰지 않는다. 소문자는 로케일을 타지 않게 {@link
 * Locale#ROOT}로 바꾼다(기기마다 같은 입력이 다른 문자열이 되지 않게).
 */
final class LobbySearchText {

  /** 검색어 길이 상한(코드 포인트) — 웹과 같은 기준으로 앞뒤를 걷고 NFC로 모은 뒤, 공백을 빼기 전에 센다. */
  static final int MAX_LENGTH = 50;

  private LobbySearchText() {}

  /**
   * 비교용 정규형.
   *
   * @return 빈 값이면 검색하지 않는다
   */
  static String normalize(String text) {
    String lower = nfc(strip(text)).toLowerCase(Locale.ROOT);
    StringBuilder out = new StringBuilder(lower.length());
    lower.codePoints().filter(cp -> !isSpace(cp)).forEach(out::appendCodePoint);
    return out.toString();
  }

  /** 길이 검사 대상 — 앞뒤를 걷고 NFC로 모은 값의 코드 포인트 수. */
  static int length(String text) {
    String measured = nfc(strip(text));
    return measured.codePointCount(0, measured.length());
  }

  /**
   * 정규화한 검색어가 원문에 들어 있는가.
   *
   * @param text 방제나 작품명 원문. null이면 들어 있지 않다
   * @param normalizedQuery {@link #normalize}를 지난 검색어
   */
  static boolean contains(String text, String normalizedQuery) {
    return text != null && normalize(text).contains(normalizedQuery);
  }

  private static String nfc(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFC);
  }

  private static String strip(String text) {
    int start = 0;
    int end = text.length();
    while (start < end) {
      int cp = text.codePointAt(start);
      if (!isSpace(cp)) {
        break;
      }
      start += Character.charCount(cp);
    }
    while (end > start) {
      int cp = text.codePointBefore(end);
      if (!isSpace(cp)) {
        break;
      }
      end -= Character.charCount(cp);
    }
    return text.substring(start, end);
  }

  private static boolean isSpace(int codePoint) {
    return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
  }
}
