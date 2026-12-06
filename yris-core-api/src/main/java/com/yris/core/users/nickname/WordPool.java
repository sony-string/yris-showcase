package com.yris.core.users.nickname;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 한 언어의 낱말 풀 — 꾸미말 한 줄과 명사 한 줄을 뽑아 붙이면 표시 이름이 된다.
 *
 * <p>검사를 생성자에 둔 것은 발급 실패를 <b>기동 실패로 앞당기기</b> 위해서다. 풀이 비었거나 닉네임에 쓸 수 없는 글자를 품었거나 조합이 길이 상한을 넘으면, 그
 * 사실은 실제로 가입이 일어나는 순간에야 드러난다 — 그때는 이미 계정 생성 트랜잭션 안이다.
 */
record WordPool(List<String> modifiers, List<String> nouns) {

  /** 저장 계약이 받는 문자 집합과 같다 — 발급 이름도 사용자가 직접 고친 이름과 같은 자리에 저장된다. */
  private static final Pattern ALLOWED = Pattern.compile("[가-힣A-Za-z]+");

  private static final int MAX_NICKNAME_LENGTH = 20;

  WordPool {
    modifiers = List.copyOf(modifiers);
    nouns = List.copyOf(nouns);
    requireNotEmpty(modifiers, "꾸미말");
    requireNotEmpty(nouns, "명사");
    modifiers.forEach(WordPool::requireAllowedCharacters);
    nouns.forEach(WordPool::requireAllowedCharacters);
    requireComposableWithinLimit(modifiers, nouns);
  }

  /** 꾸미말 + 명사 붙여쓰기. 각 낱말의 첫 글자를 대문자로 올리므로 영어는 낱말 경계가 이름에서 보인다. */
  String compose(SecureRandom random) {
    return capitalize(pick(modifiers, random)) + capitalize(pick(nouns, random));
  }

  /** 풀에 실린 낱말 전부 — 기동 시 금칙어 대조가 훑는 대상이다. */
  List<String> words() {
    return Stream.concat(modifiers.stream(), nouns.stream()).toList();
  }

  private static String pick(List<String> words, SecureRandom random) {
    return words.get(random.nextInt(words.size()));
  }

  /** 한글 음절에는 대문자 개념이 없어 아무 일도 일어나지 않는다 — 언어별 분기를 두지 않는 이유다. */
  private static String capitalize(String word) {
    return word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
  }

  private static void requireNotEmpty(List<String> words, String role) {
    if (words.isEmpty()) {
      throw new IllegalStateException("%s 풀이 비어 있습니다 — 이름을 발급할 수 없습니다.".formatted(role));
    }
  }

  private static void requireAllowedCharacters(String word) {
    if (!ALLOWED.matcher(word).matches()) {
      throw new IllegalStateException("완성형 음절·영문 밖 문자를 품은 낱말입니다: %s".formatted(word));
    }
  }

  private static void requireComposableWithinLimit(List<String> modifiers, List<String> nouns) {
    int longest = longestOf(modifiers) + longestOf(nouns);
    if (longest > MAX_NICKNAME_LENGTH) {
      throw new IllegalStateException(
          "가장 긴 조합이 %d자로 상한 %d자를 넘습니다.".formatted(longest, MAX_NICKNAME_LENGTH));
    }
  }

  private static int longestOf(List<String> words) {
    return words.stream().mapToInt(String::length).max().orElse(0);
  }
}
