package com.yris.cowatch.chat.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntPredicate;
import lombok.extern.slf4j.Slf4j;

/**
 * 단어 목록 — 파일 줄을 항목 종류(한글·라틴·기호)로 나눈다(SPEC-FDH-240-cleanbot-api §3.1).
 *
 * <p>항목 종류는 셋뿐이다. 숫자·기호가 섞인 항목({@code i8새}·{@code ⓢ발}·{@code 18})은 버린다 — 일부만 남기면 {@code 새}처럼 짧은 조각이
 * 되어 정상 문장을 대량으로 가리고, 예외에서는 {@code 8시발}이 {@code 시발}이 되어 금칙어를 통째로 덮는다.
 */
@Slf4j
public final class ProfanityWordList {

  private final Set<String> hangul;
  private final Set<String> latin;
  private final Set<String> symbols;
  private final int dropped;

  private ProfanityWordList(
      Set<String> hangul, Set<String> latin, Set<String> symbols, int dropped) {
    this.hangul = Set.copyOf(hangul);
    this.latin = Set.copyOf(latin);
    this.symbols = Set.copyOf(symbols);
    this.dropped = dropped;
  }

  /**
   * 클래스패스 목록 파일들을 읽어 하나로 합친다. 파일마다 버린 항목 수를 로그에 남긴다.
   *
   * @param classpathResources UTF-8 목록 파일 경로
   * @throws IllegalStateException 파일을 읽지 못하면 — 판정 없이 뜬 서버가 모든 메시지를 통과시키지 않게 기동을 실패시킨다
   */
  public static ProfanityWordList load(String... classpathResources) {
    List<String> lines = new ArrayList<>();
    for (String resource : classpathResources) {
      List<String> fileLines = read(resource);
      ProfanityWordList file = parse(fileLines);
      log.info(
          "moderation word list loaded file={} entries={} dropped={}",
          resource,
          file.size(),
          file.dropped());
      lines.addAll(fileLines);
    }
    return parse(lines);
  }

  /**
   * 목록 줄들을 읽는다. 앞뒤 공백을 빼고, 빈 줄과 {@code #}로 시작하는 줄은 무시하며, 중복은 하나로 합친다.
   *
   * @param lines 파일 줄
   */
  public static ProfanityWordList parse(Collection<String> lines) {
    Set<String> hangul = new LinkedHashSet<>();
    Set<String> latin = new LinkedHashSet<>();
    Set<String> symbols = new LinkedHashSet<>();
    int dropped = 0;
    for (String line : lines) {
      String entry = line.strip();
      if (entry.isEmpty() || entry.startsWith("#")) {
        continue;
      }
      String prepared = prepare(entry);
      if (only(prepared, ProfanityWordList::isHangulOrSpace)) {
        hangul.add(JamoComposer.compose(prepared.replace(" ", "")));
      } else if (only(prepared, ProfanityWordList::isLatinOrSpace)) {
        latin.add(String.join(" ", prepared.split(" +")));
      } else if (prepared.chars().noneMatch(ProfanityWordList::isHangulLatinOrDigit)) {
        symbols.add(prepared);
      } else {
        dropped++;
      }
    }
    return new ProfanityWordList(hangul, latin, symbols, dropped);
  }

  /**
   * 대조 규칙 1 — 소문자({@link Locale#ROOT})로 바꾸고 전각 라틴 글자·숫자·기호(U+FF01–FF5E)를 반각으로 바꾼다. 목록 항목과 본문이 같은
   * 함수를 거친다.
   */
  static String prepare(String text) {
    char[] chars = text.toLowerCase(Locale.ROOT).toCharArray();
    for (int i = 0; i < chars.length; i++) {
      if (chars[i] >= 0xFF01 && chars[i] <= 0xFF5E) {
        chars[i] = Character.toLowerCase((char) (chars[i] - 0xFEE0));
      }
    }
    return new String(chars);
  }

  /** 한글 항목 — 자모를 합성하고 공백을 뺐다. */
  public Set<String> hangul() {
    return hangul;
  }

  /** 라틴 항목 — 단어 사이 공백 하나. */
  public Set<String> latin() {
    return latin;
  }

  /** 기호 항목. */
  public Set<String> symbols() {
    return symbols;
  }

  /** 숫자·기호가 섞여 버린 항목 수. */
  public int dropped() {
    return dropped;
  }

  /** 쓰는 항목이 하나도 없는가. */
  public boolean isEmpty() {
    return size() == 0;
  }

  private int size() {
    return hangul.size() + latin.size() + symbols.size();
  }

  private static List<String> read(String resource) {
    try (InputStream in = ProfanityWordList.class.getClassLoader().getResourceAsStream(resource)) {
      if (in == null) {
        throw new IllegalStateException("모더레이션 목록 파일이 없습니다: " + resource);
      }
      return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
    } catch (IOException e) {
      throw new IllegalStateException("모더레이션 목록 파일을 읽지 못했습니다: " + resource, e);
    }
  }

  private static boolean only(String prepared, IntPredicate allowed) {
    return prepared.chars().allMatch(allowed);
  }

  private static boolean isHangulOrSpace(int c) {
    return c == ' ' || JamoComposer.isHangul((char) c);
  }

  private static boolean isLatinOrSpace(int c) {
    return c == ' ' || c >= 'a' && c <= 'z';
  }

  private static boolean isHangulLatinOrDigit(int c) {
    return JamoComposer.isHangul((char) c) || c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
  }
}
