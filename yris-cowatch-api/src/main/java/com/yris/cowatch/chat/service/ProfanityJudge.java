package com.yris.cowatch.chat.service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 욕설 판정기 — 본문 하나를 통과·가림(욕설)으로 판정한다(SPEC-FDH-240-cleanbot-api §3.1 대조 규칙).
 *
 * <p>본문만 받는다. 보낸 사람·받는 사람·방·클린챗 설정을 모르므로 같은 본문은 누구에게나 같은 결과다. 불변 객체라 여러 스레드가 동시에 불러도 된다.
 *
 * <p>띄어쓰기는 경계다 — 한 글자 어절이 이어질 때만 붙여 본다({@code 시 발}). 그래서 {@code 택시 발견}의 {@code 시}·{@code 발}은 만나지
 * 않는다. 어절 안에서는 표기 되돌리기({@link NicknameNormalizer}) 후보마다 한글은 부분 문자열로, 라틴은 단어 단위로 찾는다.
 *
 * <p>단순 대조(한글 {@code indexOf} 반복 · 한 단어 라틴 항목 {@code HashSet})다. 운영 목록 약 1,360항목에서 200자 통과 문장이 약
 * 0.2ms다(2026-10-01 실측). 항목이 수천 개로 늘면 Aho–Corasick 같은 다중 패턴 대조로 바꾼다(ARCH-FDH-240 §7).
 */
public final class ProfanityJudge {

  private final List<String> hangul;
  private final List<String> headOnly;
  private final List<String> exceptions;
  private final Set<String> latinWords;
  private final List<List<String>> latinPhrases;
  private final List<String> symbols;

  /**
   * @param profanity 금칙어
   * @param headOnly 어절 첫머리에서만 거는 금칙어 — 한글 항목만 쓰고, 다른 목록의 같은 항목보다 우선한다
   * @param exceptions 금칙어를 품은 정상 단어 — 한글 항목만 쓴다
   * @throws IllegalStateException 금칙어 항목이 0개면 — 판정 없이 뜬 서버가 모든 메시지를 통과시키지 않게 기동을 실패시킨다
   */
  public ProfanityJudge(
      ProfanityWordList profanity, ProfanityWordList headOnly, ProfanityWordList exceptions) {
    if (profanity.isEmpty() && headOnly.hangul().isEmpty()) {
      throw new IllegalStateException("모더레이션 금칙어 항목이 0개입니다");
    }
    this.headOnly = List.copyOf(headOnly.hangul());
    this.hangul =
        profanity.hangul().stream().filter(word -> !headOnly.hangul().contains(word)).toList();
    this.exceptions = List.copyOf(exceptions.hangul());
    this.latinWords =
        profanity.latin().stream()
            .filter(word -> !word.contains(" "))
            .collect(Collectors.toUnmodifiableSet());
    this.latinPhrases =
        profanity.latin().stream()
            .filter(word -> word.contains(" "))
            .map(phrase -> List.of(phrase.split(" ")))
            .toList();
    this.symbols = List.copyOf(profanity.symbols());
  }

  /**
   * 본문을 판정한다.
   *
   * @param text 정규화된 본문
   * @return 넘어가지 않은 금칙어 출현이 하나라도 있으면 {@link ModerationStatus#PROFANITY}
   */
  public ModerationStatus judge(String text) {
    String prepared = ProfanityWordList.prepare(text);
    for (String symbol : symbols) {
      if (prepared.contains(symbol)) {
        return ModerationStatus.PROFANITY;
      }
    }
    List<List<String>> candidatesPerWord =
        words(prepared).stream().map(NicknameNormalizer::candidates).toList();
    for (List<String> candidates : candidatesPerWord) {
      for (String candidate : Set.copyOf(candidates)) {
        if (hasHangulEntry(hangulOnly(candidate)) || hasLatinWord(candidate)) {
          return ModerationStatus.PROFANITY;
        }
      }
    }
    return hasLatinPhrase(candidatesPerWord) ? ModerationStatus.PROFANITY : ModerationStatus.CLEAN;
  }

  /** 대조 규칙 2 — 공백으로 나누고, 잡음을 뺀 길이가 1인 어절이 이어지면 그것끼리 붙인다. */
  private static List<String> words(String prepared) {
    List<String> words = new ArrayList<>();
    StringBuilder letters = new StringBuilder();
    for (String word : prepared.strip().split("\\s+")) {
      if (NicknameNormalizer.stripNoise(word).length() == 1) {
        letters.append(word);
        continue;
      }
      if (!letters.isEmpty()) {
        words.add(letters.toString());
        letters.setLength(0);
      }
      words.add(word);
    }
    if (!letters.isEmpty()) {
      words.add(letters.toString());
    }
    return words;
  }

  /** 대조 규칙 4 — 첫머리 전용 항목은 첫 자리에서만, 나머지는 어디서든. 출현을 예외가 통째로 덮으면 넘어간다. */
  private boolean hasHangulEntry(String body) {
    if (body.isEmpty()) {
      return false;
    }
    for (String word : headOnly) {
      if (body.startsWith(word) && !covered(body, 0, word.length())) {
        return true;
      }
    }
    for (String word : hangul) {
      for (int at = body.indexOf(word); at >= 0; at = body.indexOf(word, at + 1)) {
        if (!covered(body, at, at + word.length())) {
          return true;
        }
      }
    }
    return false;
  }

  private boolean covered(String body, int start, int end) {
    for (String exception : exceptions) {
      for (int at = body.indexOf(exception);
          at >= 0 && at <= start;
          at = body.indexOf(exception, at + 1)) {
        if (end <= at + exception.length()) {
          return true;
        }
      }
    }
    return false;
  }

  /** 대조 규칙 5 — 한 단어 항목은 후보의 a–z 토큰과 같으면 건다. */
  private boolean hasLatinWord(String candidate) {
    for (String token : latinTokens(candidate)) {
      if (latinWords.contains(token)) {
        return true;
      }
    }
    return false;
  }

  /** 대조 규칙 5 — 여러 단어 항목은 어절 경계를 넘어 같은 순서로 이어진 토큰 열로 찾는다. 어절마다 같은 단계의 후보끼리 잇는다. */
  private boolean hasLatinPhrase(List<List<String>> candidatesPerWord) {
    if (latinPhrases.isEmpty()) {
      return false;
    }
    for (int rank = 0; rank < NicknameNormalizer.CANDIDATE_COUNT; rank++) {
      List<String> tokens = new ArrayList<>();
      for (List<String> candidates : candidatesPerWord) {
        if (!candidates.isEmpty()) {
          tokens.addAll(latinTokens(candidates.get(rank)));
        }
      }
      for (List<String> phrase : latinPhrases) {
        if (Collections.indexOfSubList(tokens, phrase) >= 0) {
          return true;
        }
      }
    }
    return false;
  }

  private static String hangulOnly(String candidate) {
    StringBuilder body = new StringBuilder(candidate.length());
    for (int i = 0; i < candidate.length(); i++) {
      if (JamoComposer.isHangul(candidate.charAt(i))) {
        body.append(candidate.charAt(i));
      }
    }
    return body.toString();
  }

  private static List<String> latinTokens(String candidate) {
    List<String> tokens = new ArrayList<>();
    int start = -1;
    for (int i = 0; i <= candidate.length(); i++) {
      boolean letter =
          i < candidate.length() && candidate.charAt(i) >= 'a' && candidate.charAt(i) <= 'z';
      if (letter && start < 0) {
        start = i;
      } else if (!letter && start >= 0) {
        tokens.add(candidate.substring(start, i));
        start = -1;
      }
    }
    return tokens;
  }
}
