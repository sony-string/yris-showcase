package com.yris.core.users.moderation;

import java.util.HashMap;
import java.util.Map;

/**
 * 한글 낱자를 음절로 되돌린다 — 정규화 S6.
 *
 * <p>한글 표(초성 19 · 중성 21 · 종성 28)의 유일한 거처다. 표를 두 곳에 두면 한쪽만 고쳐도 컴파일이 통과하고, 그 어긋남은 "어떤 우회 표기가 안 걸린다"는
 * 형태로만 드러나 테스트가 짚지 않으면 보이지 않는다.
 *
 * <p>합성하지 못하는 낱자(초성 없이 온 모음, 종성 자리에 못 오는 자음)는 그대로 남긴다 — 뒤 단계가 낱자인 채로 대조한다.
 *
 * <p>합성 경로는 둘이다. 사람이 낱자로 적은 글자는 {@link #compose}가, 자판으로 친 키 순서는 {@link #composeKeystrokes}가 맡는다. 두
 * 경로가 같은 표와 같은 음절 산식을 쓰도록 자판 쪽 표(겹모음·겹받침의 두 키 조합)도 여기 둔다.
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

  /**
   * 두벌식 자판의 겹모음 — 「앞 모음 + 뒤 모음 → 겹모음」. 자판에 키가 없는 모음은 두 번 쳐서 만든다({@code ㅗ}+{@code ㅏ} → {@code ㅘ}).
   * {@code ㅒ}·{@code ㅖ}는 Shift 키가 따로 있어 여기 없다.
   */
  private static final Map<String, Character> TYPED_MEDIALS =
      Map.of("ㅗㅏ", 'ㅘ', "ㅗㅐ", 'ㅙ', "ㅗㅣ", 'ㅚ', "ㅜㅓ", 'ㅝ', "ㅜㅔ", 'ㅞ', "ㅜㅣ", 'ㅟ', "ㅡㅣ", 'ㅢ');

  /** 두벌식 자판의 겹받침 — 「앞 받침 + 뒤 자음 → 겹받침」. 뒤에 모음이 오면 뒤 자음만 다음 음절의 초성으로 넘어간다. */
  private static final Map<String, Character> TYPED_FINALS =
      Map.ofEntries(
          Map.entry("ㄱㅅ", 'ㄳ'),
          Map.entry("ㄴㅈ", 'ㄵ'),
          Map.entry("ㄴㅎ", 'ㄶ'),
          Map.entry("ㄹㄱ", 'ㄺ'),
          Map.entry("ㄹㅁ", 'ㄻ'),
          Map.entry("ㄹㅂ", 'ㄼ'),
          Map.entry("ㄹㅅ", 'ㄽ'),
          Map.entry("ㄹㅌ", 'ㄾ'),
          Map.entry("ㄹㅍ", 'ㄿ'),
          Map.entry("ㄹㅎ", 'ㅀ'),
          Map.entry("ㅂㅅ", 'ㅄ'));

  /** {@link #TYPED_FINALS}의 역 — 겹받침 → 「남는 받침 · 넘어가는 자음」. 같은 표에서 만들어 두 표가 어긋날 수 없다. */
  private static final Map<Character, String> SPLIT_FINALS = splitFinals();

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
   * 두벌식 자판으로 친 낱자 순서를 입력기가 하듯 음절로 조립한다 — 자판 읽기({@link DubeolsikReader}) 전용이다.
   *
   * <p>{@link #compose}와 따로 두는 것은 입력의 성격이 달라서다. {@link #compose}가 받는 것은 사람이 낱자로 <b>적은</b> 글자라
   * 겹모음·겹받침이 이미 한 글자({@code ㅘ}·{@code ㄺ})로 온다. 자판으로 <b>친</b> 순서는 그것을 두 키로 나눠 치므로({@code ㅗ}·{@code
   * ㅏ}), 입력기의 조립 규칙을 그대로 밟아야 사람이 화면에서 본 글자가 나온다. 정규화 경로의 {@link #compose}를 이 규칙으로 바꾸지 않는 것은 금칙어 대조가
   * 지금 내는 결과를 건드리지 않기 위해서다.
   *
   * <p>규칙(입력기와 같다):
   *
   * <ul>
   *   <li>겹모음은 붙여 친 두 모음을 합친다({@code ghkd} → {@code 황}).
   *   <li>받침 뒤에 자음이 오면 겹받침이 되는 짝만 합치고, 아니면 다음 음절의 초성이 된다.
   *   <li>받침 뒤에 모음이 오면 받침은 다음 음절의 초성으로 넘어간다 — 겹받침이면 뒤 자음만 넘어간다({@code dlfrdj} → {@code 읽어}, {@code
   *       dlfrj} → {@code 일거}).
   *   <li>받침이 될 수 없는 자음({@code ㄸ}·{@code ㅃ}·{@code ㅉ})은 다음 음절의 초성이 된다.
   * </ul>
   *
   * <p>음절이 되지 못한 낱자(초성 없는 모음, 모음을 못 만난 자음)는 낱자인 채로 남는다 — 「온전한 음절인가」는 부르는 쪽이 이것으로 가린다. 낱자가 아닌 글자는 조립
   * 중인 음절을 끊고 그대로 지나간다.
   */
  static String composeKeystrokes(String jamo) {
    KeystrokeBuffer buffer = new KeystrokeBuffer(jamo.length());
    for (int index = 0; index < jamo.length(); index++) {
      char c = jamo.charAt(index);
      if (isCompatibilityVowel(c)) {
        buffer.vowel(c);
      } else if (INITIALS.indexOf(c) >= 0) {
        buffer.consonant(c);
      } else {
        buffer.other(c);
      }
    }
    return buffer.finish();
  }

  /**
   * 낱자만으로 이뤄졌는가 — 목록 항목의 적재 검사에 쓴다.
   *
   * <p>저장 경로의 닉네임은 완성형 음절·영문·숫자만 허용하므로(요청 검증) 낱자만 남는 항목은 어떤 입력과도 만나지 못한다. 그런 항목을 조용히 두면 "목록에 넣었는데 안
   * 걸린다"가 되므로 기동에서 터뜨린다.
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

  private static Map<Character, String> splitFinals() {
    Map<Character, String> split = new HashMap<>();
    TYPED_FINALS.forEach((pair, compound) -> split.put(compound, pair));
    return Map.copyOf(split);
  }

  /** 초성·중성·종성 자리에서 음절 코드를 만든다. {@code finalJamo}가 {@code 0}이면 받침 없음이다. */
  private static char syllableOf(char initial, char medial, char finalJamo) {
    int finalIndex = finalJamo == 0 ? 0 : FINALS.indexOf(finalJamo);
    return (char)
        (SYLLABLE_BASE
            + (INITIALS.indexOf(initial) * MEDIAL_COUNT + MEDIALS.indexOf(medial)) * FINAL_COUNT
            + finalIndex);
  }

  /**
   * 입력기의 조립 상태 — 지금 만들고 있는 음절 하나(초성·중성·종성, 빈 자리는 {@code 0})와 이미 확정한 글자들.
   *
   * <p>종성은 초성과 중성이 모두 있을 때만 생긴다. 그래서 「종성이 있다」는 「온전한 음절을 만들고 있다」와 같은 말이다.
   */
  private static final class KeystrokeBuffer {

    private final StringBuilder committed;
    private char initial;
    private char medial;
    private char finalJamo;

    KeystrokeBuffer(int capacity) {
      this.committed = new StringBuilder(capacity);
    }

    void consonant(char c) {
      if (medial == 0) {
        // 빈 자리이거나 초성만 있다 — 초성만 있었다면 그 자음은 모음을 못 만난 낱자로 확정된다.
        commit();
        initial = c;
        return;
      }
      if (initial == 0) {
        // 초성 없는 모음 뒤의 자음은 받침이 될 수 없다.
        commit();
        initial = c;
        return;
      }
      if (finalJamo == 0) {
        if (FINALS.indexOf(c) > 0) {
          finalJamo = c;
        } else {
          commit();
          initial = c;
        }
        return;
      }
      Character compound = TYPED_FINALS.get("" + finalJamo + c);
      if (compound != null) {
        finalJamo = compound;
      } else {
        commit();
        initial = c;
      }
    }

    void vowel(char v) {
      if (medial == 0) {
        medial = v;
        return;
      }
      if (finalJamo == 0) {
        Character compound = TYPED_MEDIALS.get("" + medial + v);
        if (compound != null) {
          medial = compound;
        } else {
          commit();
          medial = v;
        }
        return;
      }
      // 받침 뒤의 모음 — 받침(겹받침이면 뒤 자음)이 이 모음의 초성으로 넘어간다.
      String split = SPLIT_FINALS.get(finalJamo);
      char carried;
      if (split == null) {
        carried = finalJamo;
        finalJamo = 0;
      } else {
        finalJamo = split.charAt(0);
        carried = split.charAt(1);
      }
      commit();
      initial = carried;
      medial = v;
    }

    void other(char c) {
      commit();
      committed.append(c);
    }

    String finish() {
      commit();
      return committed.toString();
    }

    private void commit() {
      if (initial != 0 && medial != 0) {
        committed.append(syllableOf(initial, medial, finalJamo));
      } else if (initial != 0) {
        committed.append(initial);
      } else if (medial != 0) {
        committed.append(medial);
      }
      initial = 0;
      medial = 0;
      finalJamo = 0;
    }
  }
}
