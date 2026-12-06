package com.yris.cowatch.chat.service;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * 우회 표기를 목록의 원형과 같은 문자열로 되돌린다 — 정규화 S1~S6.
 *
 * <p>입력은 후보 여러 벌이 된다. 반복 축약과 늘임 제거가 원형을 지나칠 수 있어({@code 바아아보} → {@code 바아보} → {@code 바보}) 한 벌만 남기면
 * 중간 단계에서 걸릴 표기를 놓친다. 목록 항목은 사람이 원형으로 적으므로 후보를 만들지 않는다.
 *
 * <p>복사 원본: {@code yris-core-api} {@code 39cdcb1}의 {@code
 * src/main/java/com/yris/core/users/moderation/NicknameNormalizer.java}(FDH-246 닉네임 판정). 바꾼 점: ① 목록
 * 적재({@code loadWords}·{@code normalizeEntries}·{@code normalizeEntry})를 뺐다 — 채팅 목록은 {@link
 * ProfanityWordList}가 읽고, 낱자만 남는 항목을 기동 실패로 막던 닉네임 전용 검사도 함께 빠진다(채팅은 초성 항목 {@code ㅅㅂ}을 쓴다). ② 후보를
 * 집합 대신 단계 순서대로 {@value #CANDIDATE_COUNT}개 목록으로 준다 — 여러 단어 라틴 항목을 어절마다 같은 단계 후보끼리 이어 보려고.
 */
final class NicknameNormalizer {

  /** 후보 수 — 잡음만 있는 입력이 아니면 늘 이만큼이다. */
  static final int CANDIDATE_COUNT = 3;

  private NicknameNormalizer() {}

  /**
   * 사용자 입력 → 대조 후보 (S1~S6). 순서는 단계 순서다 — 반복 축약 전 · 반복 축약 뒤 · 늘임 제거 뒤. 같은 값이 겹칠 수 있다.
   *
   * @return 잡음을 걷고 남은 글자가 없으면 빈 목록
   */
  static List<String> candidates(String text) {
    String cleaned = clean(text);
    if (cleaned.isEmpty()) {
      return List.of();
    }
    String collapsed = collapseRepeats(cleaned);
    return List.of(
        JamoComposer.compose(cleaned),
        JamoComposer.compose(collapsed),
        JamoComposer.compose(dropElongation(collapsed)));
  }

  /** S1~S4 — 문자 통일과 잡음 제거까지. 후보 생성(S5)·합성(S6) 앞의 공통 구간이다. */
  private static String clean(String text) {
    return stripNoise(ConfusableMap.fold(nfkcKeepingHangul(text).toLowerCase(Locale.ROOT)));
  }

  /**
   * S1 — 비한글 구간에만 NFKC를 걸고, 들어온 조합 자모는 호환 자모로 되돌린다.
   *
   * <p>한글 구간을 통째로 NFKC에 넘기면 인접한 초성+중성만 음절로 합쳐진다. 그러면 사이에 기호가 낀 {@code ㅂ.ㅏ보}와 안 낀 {@code ㅂㅏ보}가 서로 다른
   * 형태로 갈려 같은 우회 표기가 한쪽만 걸린다. 합성은 S6 한 곳에서만 한다.
   */
  static String nfkcKeepingHangul(String text) {
    StringBuilder normalized = new StringBuilder(text.length());
    StringBuilder pending = new StringBuilder();
    for (int index = 0; index < text.length(); index++) {
      char c = JamoComposer.toCompatibilityJamo(text.charAt(index));
      if (JamoComposer.isHangul(c)) {
        normalized.append(Normalizer.normalize(pending, Normalizer.Form.NFKC));
        pending.setLength(0);
        normalized.append(c);
      } else {
        pending.append(c);
      }
    }
    return normalized.append(Normalizer.normalize(pending, Normalizer.Form.NFKC)).toString();
  }

  /** S4 — 한글 음절·호환 자모·{@code a}~{@code z}·{@code 0}~{@code 9} 밖을 전부 지운다(공백·구두점·이모지·제로폭 포함). */
  static String stripNoise(String text) {
    StringBuilder kept = new StringBuilder(text.length());
    for (int index = 0; index < text.length(); index++) {
      char c = text.charAt(index);
      if (JamoComposer.isHangul(c) || c >= 'a' && c <= 'z' || c >= '0' && c <= '9') {
        kept.append(c);
      }
    }
    return kept.toString();
  }

  /** S5-② — 같은 글자가 2회 이상 이어지면 1회로 접는다. */
  static String collapseRepeats(String text) {
    StringBuilder collapsed = new StringBuilder(text.length());
    for (int index = 0; index < text.length(); index++) {
      if (index == 0 || text.charAt(index) != text.charAt(index - 1)) {
        collapsed.append(text.charAt(index));
      }
    }
    return collapsed.toString();
  }

  /**
   * S5-③ — 늘임을 지운다.
   *
   * <p>늘임 = 직전 음절과 같은 모음을 가진 「초성 {@code ㅇ}·종성 없음」 음절({@code 바} 뒤의 {@code 아})이나 낱자 모음({@code 바} 뒤의
   * {@code ㅏ}). 반복 축약만으로는 {@code 바아아보}가 {@code 바아보}에서 멈춘다.
   */
  static String dropElongation(String text) {
    StringBuilder kept = new StringBuilder(text.length());
    for (int index = 0; index < text.length(); index++) {
      char c = text.charAt(index);
      if (kept.isEmpty() || !isElongationOf(kept.charAt(kept.length() - 1), c)) {
        kept.append(c);
      }
    }
    return kept.toString();
  }

  private static boolean isElongationOf(char previous, char current) {
    if (!JamoComposer.isSyllable(previous)) {
      return false;
    }
    boolean elongationShape =
        JamoComposer.isCompatibilityVowel(current) || JamoComposer.isBareVowelSyllable(current);
    return elongationShape
        && JamoComposer.medialIndexOf(current) == JamoComposer.medialIndexOf(previous);
  }
}
