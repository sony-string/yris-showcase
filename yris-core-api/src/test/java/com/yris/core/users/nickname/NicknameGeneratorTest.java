package com.yris.core.users.nickname;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import com.yris.core.common.Language;
import com.yris.core.common.web.AcceptLanguages;
import com.yris.core.users.moderation.NicknameModerator;
import com.yris.core.users.moderation.Verdict;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;

/** 표시 이름 발급 — 케이스 12~14·18·19. */
@ExtendWith(MockitoExtension.class)
class NicknameGeneratorTest {

  /** 100회는 "한 번 우연히 맞았다"를 걸러내는 최소선이다 — 풀 전체가 규칙을 지키는지 본다. */
  private static final int SAMPLES = 100;

  private static final String KOREAN_NICKNAME = "^[가-힣]{2,20}$";

  /** 각 낱말의 첫 글자만 대문자다 — 붙여 쓴 이름에서 낱말 경계가 보인다. */
  private static final String ENGLISH_NICKNAME = "^[A-Z][a-z]+[A-Z][a-z]+$";

  private static final int MAX_NICKNAME_LENGTH = 20;

  @Mock private NicknameModerator nicknameModerator;

  @Nested
  @DisplayName("발급 언어")
  class IssuingLanguage {

    private final NicknameGenerator generator = new NicknameGenerator();

    @Test
    @DisplayName("한국어 헤더면 한국어 풀에서 뽑는다")
    void issuesKoreanName() {
      assertThat(generator.issue(AcceptLanguages.languageOf("ko-KR,en;q=0.9")))
          .matches(KOREAN_NICKNAME);
    }

    @Test
    @DisplayName("한국어가 아니거나 헤더가 없으면 영어 풀에서 뽑는다")
    void issuesEnglishName() {
      assertThat(generator.issue(AcceptLanguages.languageOf("en-US"))).matches(ENGLISH_NICKNAME);
      assertThat(generator.issue(AcceptLanguages.languageOf("ja"))).matches(ENGLISH_NICKNAME);
      assertThat(generator.issue(AcceptLanguages.languageOf(null))).matches(ENGLISH_NICKNAME);
    }

    @Test
    @DisplayName("언어를 모르면 영어 풀에서 뽑는다")
    void fallsBackToEnglishWithoutLanguage() {
      assertThat(generator.issue(null)).matches(ENGLISH_NICKNAME);
    }
  }

  @Nested
  @DisplayName("조합 형식")
  class Composition {

    private final NicknameGenerator generator = new NicknameGenerator();

    @Test
    @DisplayName("한국어는 완성형 음절만으로 상한 안에서 나온다")
    void composesKoreanWithinLimit() {
      assertThat(issued(Language.KO))
          .allSatisfy(
              nickname ->
                  assertThat(nickname)
                      .matches(KOREAN_NICKNAME)
                      .hasSizeLessThanOrEqualTo(MAX_NICKNAME_LENGTH));
    }

    @Test
    @DisplayName("영어는 낱말마다 첫 글자가 대문자로 나온다")
    void composesEnglishWithinLimit() {
      assertThat(issued(Language.EN))
          .allSatisfy(
              nickname ->
                  assertThat(nickname)
                      .matches(ENGLISH_NICKNAME)
                      .hasSizeLessThanOrEqualTo(MAX_NICKNAME_LENGTH));
    }

    @Test
    @DisplayName("같은 이름만 되풀이하지 않는다")
    void variesAcrossIssues() {
      // 풀이 한 낱말로 줄어들어도 형식 검사는 그대로 통과한다 — 다양성은 따로 본다.
      assertThat(Set.copyOf(issued(Language.KO))).hasSizeGreaterThan(1);
    }

    private List<String> issued(Language language) {
      return IntStream.range(0, SAMPLES).mapToObj(index -> generator.issue(language)).toList();
    }
  }

  @Nested
  @DisplayName("적재 검사")
  class Loading {

    @Test
    @DisplayName("실제 리소스 풀은 그대로 올라온다")
    void loadsShippedPools() {
      given(nicknameModerator.check(any())).willReturn(Verdict.passed());

      assertThatCode(() -> new NicknameGenerator(nicknameModerator)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("스프링은 금칙어까지 대조하는 생성자를 고른다")
    void springPicksTheModeratingConstructor() {
      // 생성자가 둘이라 @Autowired가 빠지면 스프링이 인자 없는 쪽을 골라 풀 검사가 조용히 사라진다.
      // 그 사고는 예외가 아니라 "목록에 있는 낱말이 이름으로 발급된다"로만 드러난다.
      assertThat(
              Arrays.stream(NicknameGenerator.class.getDeclaredConstructors())
                  .filter(constructor -> constructor.isAnnotationPresent(Autowired.class))
                  .map(constructor -> List.of(constructor.getParameterTypes()))
                  .toList())
          .containsExactly(List.of(NicknameModerator.class));
    }

    @Test
    @DisplayName("완성형 음절·영문 밖 문자를 품은 낱말이 있으면 기동에 실패한다")
    void rejectsDisallowedCharacters() {
      // 공백이 들어간 항목은 저장 계약의 문자 검사를 통과하지 못하는 이름을 만든다.
      assertThatThrownBy(() -> new WordPool(List.of("조용한 고양이"), List.of("고양이")))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("조용한 고양이");
    }

    @Test
    @DisplayName("가장 긴 조합이 20자를 넘으면 기동에 실패한다")
    void rejectsTooLongCombination() {
      assertThatThrownBy(() -> new WordPool(List.of("아주아주무척이나대단히엄청나게굉장히"), List.of("고슴도치")))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("20자");
    }

    @Test
    @DisplayName("어느 한쪽 풀이 비면 기동에 실패한다")
    void rejectsEmptyPool() {
      assertThatThrownBy(() -> new WordPool(List.of(), List.of("고양이")))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("꾸미말");
      assertThatThrownBy(() -> new WordPool(List.of("조용한"), List.of()))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("명사");
    }

    @Test
    @DisplayName("풀 낱말이 금칙어에 걸리면 기동에 실패한다")
    void rejectsForbiddenWordInPool() {
      // 발급 이름은 요청 경로에서 판정을 타지 않는다 — 풀과 목록의 어긋남을 잡는 자리가 여기뿐이다.
      given(nicknameModerator.check("바보")).willReturn(Verdict.rejected("바보", "바보"));
      Map<Language, WordPool> pools =
          Map.of(Language.KO, new WordPool(List.of("바보"), List.of("고양이")));

      assertThatThrownBy(() -> new NicknameGenerator(pools, nicknameModerator))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("바보");
    }
  }
}
