package com.yris.admin.cowatchbot.service.moderation;

/**
 * 한글 낱자를 음절로 되돌린다 — 정규화 S6.
 *
 * <p>한글 표(초성 19 · 중성 21 · 종성 28)의 유일한 거처다. 표를 두 곳에 두면 한쪽만 고쳐도 컴파일이 통과하고, 그 어긋남은 "어떤 우회 표기가 안 걸린다"는
 * 형태로만 드러나 테스트가 짚지 않으면 보이지 않는다.
 *
 * <p>합성하지 못하는 낱자(초성 없이 온 모음, 종성 자리에 못 오는 자음)는 그대로 남긴다 — 뒤 단계가 낱자인 채로 대조한다.
 */
final class JamoComposer {

  /** 음절 코드 = {@code 0xAC00 + (초성 × 21 + 중성) × 28 + 종성}. */
  private static final char SYLLABLE_BASE = 0xAC00;

  private static final char SYLLABLE_LAST = 0xD7A3;
  private static final int MEDIAL_COUNT = 21;
  private static final int FINAL_COUNT = 28;

  private static final String INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
  private static final String MEDIALS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";

  /** 첫 칸(공백)은 "종성 없음"이다 — 인덱스를 코드 산식의 종성 값과 그대로 맞추기 위한 자리다. */
  private static final String FINALS = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";

  /** 호환 자모(U+3131~U+3163) — 사용자가 키보드로 치는 낱자다. */
  private static final char COMPAT_CONSONANT_FIRST = 'ㄱ';

  private static final char COMPAT_CONSONANT_LAST = 'ㅎ';
  private static final char COMPAT_VOWEL_FIRST = 'ㅏ';
  private static final char COMPAT_VOWEL_LAST = 'ㅣ';

  /** 조합 자모(U+1100 블록) — NFD·NFKC 경로로 들어오는 표현이다. */
  private static final char CONJOINING_INITIAL_BASE = 0x1100;

  private static final char CONJOINING_MEDIAL_BASE = 0x1161;
  private static final char CONJOINING_FINAL_BASE = 0x11A8;

  /** 초성 {@code ㅇ}의 인덱스 — 종성 없는 이 초성의 음절({@code 아}·{@code 이})이 늘임 후보다. */
  private static final int INITIAL_INDEX_IEUNG = 11;

  private JamoComposer() {}

  static boolean isSyllable(char c) {
    return c >= SYLLABLE_BASE && c <= SYLLABLE_LAST;
  }

  static boolean isCompatibilityConsonant(char c) {
    return c >= COMPAT_CONSONANT_FIRST && c <= COMPAT_CONSONANT_LAST;
  }

  static boolean isCompatibilityVowel(char c) {
    return c >= COMPAT_VOWEL_FIRST && c <= COMPAT_VOWEL_LAST;
  }

  static boolean isHangul(char c) {
    return isSyllable(c) || isCompatibilityConsonant(c) || isCompatibilityVowel(c);
  }

  /**
   * 조합 자모를 호환 자모로 되돌린다 — 그 밖의 글자는 그대로 준다.
   *
   * <p>합성을 {@link #compose} 한 곳에서만 하기 위해서다. 조합 자모를 그대로 두면 {@code NFKC}가 인접한 초성+중성 쌍만 몰래 합쳐 버려, 사이에
   * 기호가 낀 낱자({@code ㅂ.ㅏ})와 안 낀 낱자가 서로 다른 축으로 갈린다.
   */
  static char toCompatibilityJamo(char c) {
    if (c >= CONJOINING_INITIAL_BASE && c < CONJOINING_INITIAL_BASE + INITIALS.length()) {
      return INITIALS.charAt(c - CONJOINING_INITIAL_BASE);
    }
    if (c >= CONJOINING_MEDIAL_BASE && c < CONJOINING_MEDIAL_BASE + MEDIALS.length()) {
      return MEDIALS.charAt(c - CONJOINING_MEDIAL_BASE);
    }
    if (c >= CONJOINING_FINAL_BASE && c < CONJOINING_FINAL_BASE + FINALS.length() - 1) {
      return FINALS.charAt(c - CONJOINING_FINAL_BASE + 1);
    }
    return c;
  }

  /**
   * 호환 자모 연속을 음절로 합성한다.
   *
   * <p>종성 판단이 요점이다: 초성+중성 뒤에 온 자음은 <b>다음 글자가 모음이면</b> 그 모음의 초성이고, 아니면 종성이다({@code ㅂㅏㄹㅗ} → {@code
   * 바로} 대 {@code ㅂㅏㄹㄱㅗ} → {@code 발고}).
   */
  static String compose(String text) {
    StringBuilder composed = new StringBuilder(text.length());
    int index = 0;
    while (index < text.length()) {
      int consumed = composeSyllableAt(text, index, composed);
      index += consumed;
    }
    return composed.toString();
  }

  /**
   * 낱자만으로 이뤄졌는가 — 목록 항목의 적재 검사에 쓴다.
   *
   * <p>목록은 닉네임 판정기에서 옮겨 온 것이고, 닉네임은 낱자를 쓸 수 없어 낱자만 남는 항목이 영영 걸리지 않았다. 적재 규칙을 옮겨 온 그대로 두어 목록을 고칠 때
   * 같은 기준을 지키게 한다 — 이런 항목은 기동에서 터뜨린다.
   */
  static boolean isJamoOnly(String text) {
    if (text.isEmpty()) {
      return false;
    }
    return text.chars()
        .allMatch(c -> isCompatibilityConsonant((char) c) || isCompatibilityVowel((char) c));
  }

  /** 중성 인덱스 — 음절이면 그 음절의 중성, 낱자 모음이면 그 모음, 그 밖은 {@code -1}. */
  static int medialIndexOf(char c) {
    if (isSyllable(c)) {
      return (c - SYLLABLE_BASE) % (MEDIAL_COUNT * FINAL_COUNT) / FINAL_COUNT;
    }
    if (isCompatibilityVowel(c)) {
      return MEDIALS.indexOf(c);
    }
    return -1;
  }

  /** 초성이 {@code ㅇ}이고 종성이 없는 음절({@code 아}·{@code 이}) — 앞 음절의 모음을 늘이는 표기의 재료다. */
  static boolean isBareVowelSyllable(char c) {
    if (!isSyllable(c)) {
      return false;
    }
    int offset = c - SYLLABLE_BASE;
    return offset / (MEDIAL_COUNT * FINAL_COUNT) == INITIAL_INDEX_IEUNG
        && offset % FINAL_COUNT == 0;
  }

  /** {@code index} 자리에서 음절 하나를 만들어 {@code composed}에 붙이고, 읽은 글자 수를 돌려준다. */
  private static int composeSyllableAt(String text, int index, StringBuilder composed) {
    int initial = INITIALS.indexOf(text.charAt(index));
    boolean medialFollows =
        index + 1 < text.length() && isCompatibilityVowel(text.charAt(index + 1));
    if (initial < 0 || !medialFollows) {
      composed.append(text.charAt(index));
      return 1;
    }
    int medial = MEDIALS.indexOf(text.charAt(index + 1));
    int finalIndex = finalIndexAt(text, index + 2);
    composed.append(
        (char) (SYLLABLE_BASE + (initial * MEDIAL_COUNT + medial) * FINAL_COUNT + finalIndex));
    return finalIndex > 0 ? 3 : 2;
  }

  /** {@code index}의 자음을 종성으로 삼을지 — 다음 글자가 모음이면 그 자음은 다음 음절의 초성이다. */
  private static int finalIndexAt(String text, int index) {
    if (index >= text.length()) {
      return 0;
    }
    int candidate = FINALS.indexOf(text.charAt(index));
    if (candidate <= 0) {
      return 0;
    }
    boolean nextIsVowel = index + 1 < text.length() && isCompatibilityVowel(text.charAt(index + 1));
    return nextIsVowel ? 0 : candidate;
  }
}
