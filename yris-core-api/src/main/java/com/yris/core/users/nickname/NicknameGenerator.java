package com.yris.core.users.nickname;

import com.yris.core.common.Language;
import com.yris.core.users.moderation.NicknameModerator;
import com.yris.core.users.moderation.Verdict;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * 가입 트랜잭션이 쓰는 표시 이름 발급기 — 낱말 풀에서 꾸미말과 명사를 하나씩 뽑아 붙인다.
 *
 * <p>발급 이름은 금칙어 판정을 타지 않는다. 대신 <b>풀 자체를</b> 기동 시 한 번 판정에 걸어 둔다 — 요청마다 검사하면 "우리가 고른 이름이 우리 목록에 걸려
 * 가입이 실패하는" 경로가 생기고, 검사를 아예 두지 않으면 목록과 풀이 어긋난 채로 배포된다.
 *
 * <p>난수는 {@link SecureRandom}이다. 이름이 비밀은 아니지만 발급 순서가 예측되면 같은 순간에 가입한 사람들끼리 이름이 줄줄이 겹친다.
 *
 * @see WordPool
 */
@Component
public class NicknameGenerator {

  private static final String RESOURCE_PREFIX = "users/nickname/";
  private static final String COMMENT_PREFIX = "#";

  private static final SecureRandom RANDOM = new SecureRandom();

  private final Map<Language, WordPool> pools;

  /**
   * 리소스에서 낱말 풀을 올린다 — 문자 집합·길이·빈 풀 검사가 여기서 돈다.
   *
   * <p>스프링 컨텍스트 밖(Flyway 마이그레이션)에서 쓰는 자리다. 금칙어 대조는 같은 배포의 빈 생성자가 이미 하므로 여기서 되풀이하지 않는다.
   */
  public NicknameGenerator() {
    this.pools = loadFromResources();
  }

  /** 스프링 빈 생성자 — 위 검사에 금칙어 대조를 더한다. */
  @Autowired
  public NicknameGenerator(NicknameModerator nicknameModerator) {
    this(loadFromResources(), nicknameModerator);
  }

  /** 파일 없이 풀을 직접 주는 생성자 — 단위 테스트 픽스처용이다. */
  NicknameGenerator(Map<Language, WordPool> pools, NicknameModerator nicknameModerator) {
    this.pools = Map.copyOf(pools);
    this.pools.values().forEach(pool -> rejectForbiddenWords(pool, nicknameModerator));
  }

  /**
   * 이름 발급 — 같은 이름이 겹쳐도 다시 뽑지 않는다. 구분은 식별 코드가 맡는다.
   *
   * @param language 발급 언어. {@code null}이면 영어다(헤더가 없는 가입의 기본값)
   */
  public String issue(Language language) {
    return pools.get(language == null ? Language.EN : language).compose(RANDOM);
  }

  private static Map<Language, WordPool> loadFromResources() {
    Map<Language, WordPool> pools = new EnumMap<>(Language.class);
    for (Language language : Language.values()) {
      String prefix = language.code();
      pools.put(
          language,
          new WordPool(readEntries(prefix + "-modifiers.txt"), readEntries(prefix + "-nouns.txt")));
    }
    return pools;
  }

  /** {@code #} 주석 줄과 빈 줄을 버리고 앞뒤 공백을 턴다 — 모더레이션 목록 파일과 같은 형식이다. */
  private static List<String> readEntries(String fileName) {
    ClassPathResource resource = new ClassPathResource(RESOURCE_PREFIX + fileName);
    try (BufferedReader reader =
        new BufferedReader(
            new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
      return reader
          .lines()
          .map(String::trim)
          .filter(line -> !line.isEmpty() && !line.startsWith(COMMENT_PREFIX))
          .toList();
    } catch (IOException missingResource) {
      throw new IllegalStateException("낱말 풀을 읽지 못했습니다: %s".formatted(fileName), missingResource);
    }
  }

  private static void rejectForbiddenWords(WordPool pool, NicknameModerator nicknameModerator) {
    for (String word : pool.words()) {
      Verdict verdict = nicknameModerator.check(word);
      if (verdict.rejected()) {
        throw new IllegalStateException(
            "금칙어에 걸리는 낱말이 풀에 있습니다: word=%s, matchedWord=%s".formatted(word, verdict.matchedWord()));
      }
    }
  }
}
