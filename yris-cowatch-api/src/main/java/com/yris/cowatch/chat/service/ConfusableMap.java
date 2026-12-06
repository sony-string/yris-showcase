package com.yris.cowatch.chat.service;

import java.util.Map;

/**
 * 글자 모양을 빌린 우회 표기를 원래 글자로 되돌린다 — 정규화 S3.
 *
 * <p>표는 숫자·기호까지다. 키릴 {@code а}·그리스 {@code ο} 같은 타 문자계 동형은 <b>치환하지 않는다</b> — 어차피 뒤 단계가 허용 문자 집합 밖으로
 * 보고 지우므로, 치환표를 늘리면 잡는 것은 같고 표만 길어진다.
 *
 * <p>복사 원본: {@code yris-core-api} {@code 39cdcb1}의 {@code
 * src/main/java/com/yris/core/users/moderation/ConfusableMap.java}(FDH-246 닉네임 판정). 바꾼 점: 닉네임 저장 경로
 * 설명을 지웠다 — 채팅 본문은 숫자·기호를 막지 않아 표 전체가 닿는다.
 */
final class ConfusableMap {

  /** 숫자·기호 → 영문. 모양이 같아 눈으로는 구별되지 않는 것만 담는다. */
  private static final Map<Character, Character> FOLDED =
      Map.of('0', 'o', '3', 'e', '4', 'a', '5', 's', '$', 's', '@', 'a');

  /** 문맥으로 갈리는 글자 — 한글 옆이면 모음 {@code ㅣ}, 아니면 영문 {@code i}(또는 그대로)다. */
  private static final String CONTEXT_SENSITIVE = "1l";

  private static final char HANGUL_I = 'ㅣ';
  private static final char LATIN_I = 'i';

  private ConfusableMap() {}

  static String fold(String text) {
    StringBuilder folded = new StringBuilder(text.length());
    for (int index = 0; index < text.length(); index++) {
      folded.append(foldAt(text, index));
    }
    return folded.toString();
  }

  /**
   * {@code 1}·{@code l}의 앞뒤를 <b>치환 전 원문</b>에서 본다.
   *
   * <p>치환 결과를 다시 문맥으로 쓰면 앞 글자의 판정이 뒤 글자의 판정을 바꿔 같은 입력이 읽는 방향에 따라 달라진다.
   */
  private static char foldAt(String text, int index) {
    char current = text.charAt(index);
    if (CONTEXT_SENSITIVE.indexOf(current) >= 0) {
      boolean besideHangul =
          index > 0 && JamoComposer.isHangul(text.charAt(index - 1))
              || index + 1 < text.length() && JamoComposer.isHangul(text.charAt(index + 1));
      if (besideHangul) {
        return HANGUL_I;
      }
      return current == '1' ? LATIN_I : current;
    }
    return FOLDED.getOrDefault(current, current);
  }
}
