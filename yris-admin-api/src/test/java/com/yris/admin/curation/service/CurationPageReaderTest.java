package com.yris.admin.curation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.crossdb.core.repository.CurationItemRepository;
import com.yris.admin.crossdb.core.repository.CurationSectionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 읽기 경계가 <strong>SQL에 무엇을 넘기는가</strong> — 조회 결과가 아니라 조회 조건을 본다.
 *
 * <p>검색어를 그대로 LIKE에 실으면 어드민이 친 {@code %}·{@code _}가 와일드카드로 해석돼 «아무 섹션이나 걸리는» 검색이 된다. 그 새는 경로는 DB
 * 위에서 돌려 봐도 초록으로 보이기 쉽다(패턴이 넓어지면 결과가 늘 뿐 오류가 아니다) — 그래서 조립된 패턴 문자열 자체를 잡아 둔다.
 *
 * <p>이스케이프 <strong>순서</strong>도 여기서만 잡힌다. 이스케이프 문자 자신을 나중에 겹치면, 앞서 붙인 이스케이프까지 한 번 더 겹쳐져 패턴이 어긋난다.
 */
class CurationPageReaderTest {

  private final CurationSectionRepository curationSectionRepository =
      mock(CurationSectionRepository.class);
  private final CurationItemRepository curationItemRepository = mock(CurationItemRepository.class);

  private final CurationPageReader reader =
      new CurationPageReader(
          curationSectionRepository,
          curationItemRepository,
          new CurationPageAssembler(new AssetUrlAssembler("https://cdn.test")));

  @Nested
  @DisplayName("검색 패턴 조립")
  class SearchPattern {

    @Test
    @DisplayName("와일드카드가 든 검색어는 글자 그대로 찾도록 이스케이프된다")
    void escapesWildcardCharacters() {
      assertThat(patternFor("50%_off")).isEqualTo("%50\\%\\_off%");
    }

    /** 이스케이프 문자를 나중에 겹치면 앞서 붙인 이스케이프까지 한 번 더 겹쳐진다 — 자신이 먼저다. */
    @Test
    @DisplayName("이스케이프 문자 자신이 먼저 겹쳐진다")
    void doublesTheEscapeCharacterFirst() {
      assertThat(patternFor("a\\b")).isEqualTo("%a\\\\b%");
    }

    /** 검색어 없음은 «전량»이다 — 빈 패턴을 지어내면 쿼리의 «거르지 않음» 분기가 죽는다. */
    @Test
    @DisplayName("검색어가 없으면 패턴도 없다")
    void keepsPatternNullWithoutSearchText() {
      assertThat(patternFor(null)).isNull();
    }

    @Test
    @DisplayName("대문자가 섞여 와도 소문자 패턴으로 나간다")
    void lowercasesThePattern() {
      assertThat(patternFor("BEGINNER")).isEqualTo("%beginner%");
    }

    private String patternFor(String searchText) {
      reader.page(null, searchText);

      ArgumentCaptor<String> pattern = ArgumentCaptor.forClass(String.class);
      then(curationSectionRepository).should().findPageRows(any(), pattern.capture());
      return pattern.getValue();
    }
  }

  @Nested
  @DisplayName("항목 조회")
  class ItemLookup {

    /** {@code IN ()}에 빈 목록을 실으면 문법 오류로 끝난다 — 0건은 조회를 시작하지 않는 것이 정답이다. */
    @Test
    @DisplayName("섹션이 하나도 없으면 항목 조회로 내려가지 않는다")
    void skipsItemQueryWithoutSections() {
      assertThat(reader.page(null, null).sections()).isEmpty();

      then(curationItemRepository).shouldHaveNoInteractions();
    }
  }
}
