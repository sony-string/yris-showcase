package com.yris.core.users.moderation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;

/**
 * 우회 표기를 목록의 원형과 같은 문자열로 되돌린다 — 정규화 S1~S6.
 *
 * <p>입력과 목록이 <b>같은 함수를 거치는 것</b>이 대조의 전제다. 그래서 목록 적재도 여기서 한다 — 두 경로가 갈리면 목록에 넣은 낱말이 조용히 안 걸린다.
 *
 * <p>입력은 후보 <b>집합</b>이 된다. 반복 축약과 늘임 제거가 원형을 지나칠 수 있어({@code 바아아보} → {@code 바아보} → {@code 바보}) 한 벌만
 * 남기면 중간 단계에서 걸릴 표기를 놓친다. 목록 항목은 사람이 원형으로 적으므로 후보를 만들지 않는다.
 *
 * <p>숫자는 두 번 본다 — 치환표로 글자로 바꾼 문자열과, 숫자를 지운 문자열. 글자 대신 쓴 숫자({@code 시1발})는 앞쪽이, 끼워 넣은 숫자({@code
 * 바2보})는 뒤쪽이 원형에 닿게 한다. 목록 항목은 숫자를 지우지 않는다 — 지우면 {@code 2012london}이 {@code london}으로 넓어져 평범한 이름을
 * 문다.
 */
final class NicknameNormalizer {

  private NicknameNormalizer() {}

  /**
   * 사용자 입력 → 대조 후보 집합 (S1~S6).
   *
   * @return 잡음을 걷고 남은 글자가 없으면 빈 집합 — 형식 위반은 요청 검증 몫이라 여기서는 통과로 읽힌다
   */
  static Set<String> candidates(String nickname) {
    String unified = unify(nickname);
    Set<String> candidates = new LinkedHashSet<>();
    addCandidates(clean(unified), candidates);
    addCandidates(clean(unified.replaceAll("[0-9]", "")), candidates);
    return Set.copyOf(candidates);
  }

  /** S5·S6 — 잡음을 걷은 문자열 하나에서 후보 셋을 만든다. 남은 글자가 없으면 아무것도 더하지 않는다. */
  private static void addCandidates(String cleaned, Set<String> candidates) {
    if (cleaned.isEmpty()) {
      return;
    }
    String collapsed = collapseRepeats(cleaned);
    candidates.add(JamoComposer.compose(cleaned));
    candidates.add(JamoComposer.compose(collapsed));
    candidates.add(JamoComposer.compose(dropElongation(collapsed)));
  }

  /** 목록 파일 → 정규화된 불변 집합. 중복은 하나로 접힌다. */
  static Set<String> loadWords(String classpathResource) {
    ClassPathResource resource = new ClassPathResource(classpathResource);
    try (BufferedReader reader =
        new BufferedReader(
            new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
      return normalizeEntries(reader.lines().toList());
    } catch (IOException missingResource) {
      throw new IllegalStateException(
          "모더레이션 목록을 읽지 못했습니다: %s".formatted(classpathResource), missingResource);
    }
  }

  /** 목록 항목들 → 정규화된 불변 집합. {@code #} 주석 줄과 빈 줄은 버린다. */
  static Set<String> normalizeEntries(Collection<String> rawEntries) {
    Set<String> words = new LinkedHashSet<>();
    for (String rawEntry : rawEntries) {
      String entry = rawEntry.trim();
      if (entry.isEmpty() || entry.startsWith("#")) {
        continue;
      }
      words.add(normalizeEntry(entry));
    }
    return Set.copyOf(words);
  }

  /**
   * 목록 항목 하나를 정규화한다 (S1~S4 · S6 — 후보 생성은 하지 않는다).
   *
   * <p>절대 걸리지 않을 항목은 기동에서 터뜨린다: 남는 글자가 없는 항목과, 낱자 자모만 남는 항목이다. 조용히 두면 "목록에 넣었는데 안 걸린다"가 배포 뒤에야
   * 드러난다.
   */
  static String normalizeEntry(String rawEntry) {
    String word = JamoComposer.compose(clean(unify(rawEntry)));
    if (word.isEmpty()) {
      throw new IllegalStateException("정규화하면 남는 글자가 없는 목록 항목입니다: %s".formatted(rawEntry));
    }
    if (JamoComposer.isJamoOnly(word)) {
      throw new IllegalStateException(
          "낱자 자모만 남는 목록 항목입니다 — 닉네임에 낱자를 쓸 수 없어 영영 걸리지 않습니다: %s".formatted(rawEntry));
    }
    return word;
  }

  /** S1·S2 — 문자 통일. */
  private static String unify(String text) {
    return nfkcKeepingHangul(text).toLowerCase(Locale.ROOT);
  }

  /** S3·S4 — 치환과 잡음 제거. 후보 생성(S5)·합성(S6) 앞의 공통 구간이다. */
  private static String clean(String unified) {
    return stripNoise(ConfusableMap.fold(unified));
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
