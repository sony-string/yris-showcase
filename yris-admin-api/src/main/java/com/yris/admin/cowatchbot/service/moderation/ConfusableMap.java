package com.yris.admin.cowatchbot.service.moderation;

import java.util.Map;

/**
 * 글자 모양을 빌린 우회 표기를 원래 글자로 되돌린다 — 정규화 S3.
 *
 * <p>표는 기호와 한글 옆의 영문 {@code l}뿐이다. <b>숫자는 바꾸지 않는다</b> — 닉네임은 숫자를 먼저 막아 숫자 치환이 무해했지만 방제는 숫자를 허용해,
 * 바꾸면 연도·회차가 금칙어로 걸린다({@code 2018년 정주행}이 {@code 1}→{@code i} 치환 뒤 목록 항목 {@code i8년}에 닿는다). 숫자를 섞은
 * 욕설 변형이 통과하는 것은 받아들인다.
 *
 * <p>키릴 {@code а}·그리스 {@code ο} 같은 타 문자계 동형은 치환하지 않는다 — 어차피 뒤 단계가 허용 문자 집합 밖으로 보고 지우므로, 치환표를 늘리면 잡는
 * 것은 같고 표만 길어진다.
 */
final class ConfusableMap {

  /** 기호 → 영문. 모양이 같아 눈으로는 구별되지 않는 것만 담는다. */
  private static final Map<Character, Character> FOLDED = Map.of('$', 's', '@', 'a');

  /** 문맥으로 갈리는 글자 — 한글 옆이면 모음 {@code ㅣ}, 아니면 그대로다. */
  private static final char LATIN_L = 'l';

  private static final char HANGUL_I = 'ㅣ';

  private ConfusableMap() {}

  static String fold(String text) {
    StringBuilder folded = new StringBuilder(text.length());
    for (int index = 0; index < text.length(); index++) {
      folded.append(foldAt(text, index));
    }
    return folded.toString();
  }

  /**
   * {@code l}의 앞뒤를 <b>치환 전 원문</b>에서 본다.
   *
   * <p>치환 결과를 다시 문맥으로 쓰면 앞 글자의 판정이 뒤 글자의 판정을 바꿔 같은 입력이 읽는 방향에 따라 달라진다.
   */
  private static char foldAt(String text, int index) {
    char current = text.charAt(index);
    if (current == LATIN_L) {
      boolean besideHangul =
          index > 0 && JamoComposer.isHangul(text.charAt(index - 1))
              || index + 1 < text.length() && JamoComposer.isHangul(text.charAt(index + 1));
      return besideHangul ? HANGUL_I : current;
    }
    return FOLDED.getOrDefault(current, current);
  }
}
