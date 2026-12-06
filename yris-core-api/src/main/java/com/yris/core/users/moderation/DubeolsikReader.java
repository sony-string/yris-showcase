package com.yris.core.users.moderation;

import java.util.Optional;

/**
 * 영문 자판 상태로 친 한글을 두벌식 배열대로 되읽는다 — 「자판 읽기」.
 *
 * <p>한영 전환 없이 두벌식 자판을 치면 {@code 씨발}이 {@code Tlqkf}로, {@code 병신}이 {@code qudtls}로 찍힌다. 영문 금칙어 대조도
 * 로마자 표기 대조도 이것을 잡지 못한다 — 글자 모양이나 소리가 아니라 <b>키 자리</b>를 빌린 우회라서다. 그래서 영문 구간을 키 자리대로 낱자로 바꾸고 입력기 규칙으로
 * 조립해({@link JamoComposer#composeKeystrokes}) 사람이 원래 치려던 글자를 만든다.
 *
 * <p>읽기 규칙:
 *
 * <ul>
 *   <li>키 → 낱자는 두벌식 표준 배열이다. 대문자는 Shift가 다른 낱자를 내는 일곱 키만 따로 읽고({@code Q} ㅃ · {@code W} ㅉ · {@code
 *       E} ㄸ · {@code R} ㄲ · {@code T} ㅆ · {@code O} ㅒ · {@code P} ㅖ), 나머지 대문자는 소문자와 같다 — Shift를
 *       눌러도 같은 낱자가 나오는 키라서다.
 *   <li>읽는 단위는 ASCII 영문자가 이어진 구간 하나다. 한글·숫자 같은 그 밖의 글자는 그대로 두고 구간의 경계로만 쓴다 — 입력기도 숫자를 치면 조립 중인 음절을
 *       끊고, 한글 부분은 이미 한글 자판으로 친 글자다. 그래서 {@code 개toRl}은 {@code 개새끼}로, {@code Tlqkf18}은 {@code
 *       씨발18}로 읽힌다.
 *   <li>구간 하나는 조립 결과가 <b>온전한 음절로만</b> 이뤄질 때만 읽는다(아래). 아니면 그 구간은 원문 그대로 둔다. 구간마다 따로 가리므로 한 닉네임 안에 읽힌
 *       구간과 원문 구간이 함께 있을 수 있다.
 * </ul>
 *
 * <p><b>「온전한 음절」 기준</b> — 조립하고 나서 낱자(초성 없는 모음, 모음을 못 만난 자음)가 하나도 남지 않을 것. 이것이 영어 단어를 잘못 막지 않는 거름이다.
 * 한글을 친 키 순서는 입력기가 남김없이 음절로 조립한다 — 사람이 화면에서 한글을 보며 친 것이라서다. 영어 단어는 자음 키가 겹치거나({@code str}) 모음 키로
 * 시작해({@code hello}) 거의 언제나 낱자가 남는다.
 *
 * <p>실측(macOS {@code /usr/share/dict/words} 23만 6천 단어를 원형·소문자·첫 글자 대문자·전부 대문자로 펼친 70만 꼴): 온전한 음절로
 * 읽히는 꼴은 1만 2천(1.7%)뿐이다. 이 거름 없이 낱자가 남아도 읽게 두면 한 음절 금칙어 {@code 썅}에 549꼴이 걸렸고({@code ACHETIDAE} →
 * {@code ㅁ초ㄸ썅ㅁㄸ}), 거름을 걸면 19꼴로 준다. 남은 19꼴은 대조 쪽 규칙({@link
 * NicknameModerator#MIN_KEYBOARD_READING_HIT_LENGTH})이 걷어 0이 된다. 흔한 영어 닉네임·이름 5천 꼴은 두 경우 모두 0이다.
 *
 * <p>읽기는 판정이 아니다 — 읽은 결과는 금칙어·예약어 대조({@link NicknameModerator})와 AI 판정의 입력으로만 쓴다. 이 클래스를 패키지 밖에 여는
 * 것은 AI 판정기(service)가 같은 읽기를 모델에 함께 보여 주기 때문이다. 상태가 없고 DB·외부 호출도 없다.
 */
public final class DubeolsikReader {

  /** 두벌식 배열 — {@code LOWER_KEYS}의 n번째 키가 {@code LOWER_JAMO}의 n번째 낱자다. */
  private static final String LOWER_KEYS = "qwertyuiopasdfghjklzxcvbnm";

  private static final String LOWER_JAMO = "ㅂㅈㄷㄱㅅㅛㅕㅑㅐㅔㅁㄴㅇㄹㅎㅗㅓㅏㅣㅋㅌㅊㅍㅠㅜㅡ";

  /** Shift가 다른 낱자를 내는 키. 그 밖의 대문자는 소문자 자리로 읽는다. */
  private static final String SHIFT_KEYS = "QWERTOP";

  private static final String SHIFT_JAMO = "ㅃㅉㄸㄲㅆㅒㅖ";

  private DubeolsikReader() {}

  /**
   * 닉네임의 자판 읽기.
   *
   * @param text 읽을 문자열({@code null} 아님) — 저장 경로라면 형식 검증을 지난 닉네임
   * @return 읽힌 구간이 하나라도 있으면 그 결과(읽지 못한 구간과 영문 밖 글자는 원문 그대로), 없으면 빈 값
   */
  public static Optional<String> read(String text) {
    StringBuilder reading = new StringBuilder(text.length());
    boolean readAny = false;
    int index = 0;
    while (index < text.length()) {
      if (!isLatinLetter(text.charAt(index))) {
        reading.append(text.charAt(index));
        index++;
        continue;
      }
      int end = index;
      while (end < text.length() && isLatinLetter(text.charAt(end))) {
        end++;
      }
      String run = text.substring(index, end);
      String composed = JamoComposer.composeKeystrokes(keystrokesOf(run));
      if (isWholeSyllables(composed)) {
        reading.append(composed);
        readAny = true;
      } else {
        reading.append(run);
      }
      index = end;
    }
    return readAny ? Optional.of(reading.toString()) : Optional.empty();
  }

  /** 영문 구간 → 키 자리의 낱자 순서. */
  static String keystrokesOf(String latinRun) {
    StringBuilder jamo = new StringBuilder(latinRun.length());
    for (int index = 0; index < latinRun.length(); index++) {
      char key = latinRun.charAt(index);
      int shifted = SHIFT_KEYS.indexOf(key);
      if (shifted >= 0) {
        jamo.append(SHIFT_JAMO.charAt(shifted));
      } else {
        jamo.append(LOWER_JAMO.charAt(LOWER_KEYS.indexOf(Character.toLowerCase(key))));
      }
    }
    return jamo.toString();
  }

  private static boolean isLatinLetter(char c) {
    return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
  }

  private static boolean isWholeSyllables(String composed) {
    return composed.chars().allMatch(c -> JamoComposer.isSyllable((char) c));
  }
}
