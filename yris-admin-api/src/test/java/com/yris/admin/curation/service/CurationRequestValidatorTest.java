package com.yris.admin.curation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.curation.dto.interdomain.command.CreateSectionCommand.ItemInput;
import com.yris.admin.curation.exception.CurationException;
import com.yris.admin.curation.service.CurationRequestValidator.ItemContent;
import com.yris.admin.curation.service.CurationRequestValidator.SectionContent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 저작 요청이 <strong>쓰기에 닿기 전에</strong> 거절되는 것들과, 통과한 값이 어떤 모양으로 정규화되는가.
 *
 * <p>검증을 애노테이션이 아니라 여기에 둔 이유가 슬러그라서, 보는 것은 «거절했는가»가 아니라 <strong>어떤 코드로 접히는가</strong>다 — 한 갈래가 다른
 * 코드로 새면 화면이 그 입력란 옆에 사유를 붙이지 못한다.
 *
 * <p>경계값을 위아래로 함께 본다. 상한 초과만 검사하면 상한이 한 칸 좁아져도 초록이 유지되고, 화면의 글자 수 세기와 서버의 잣대가 조용히 갈린다.
 */
class CurationRequestValidatorTest {

  private static final String SLUG = "beginner-friendly";
  private static final String TITLE_KO = "입문용";

  @Nested
  @DisplayName("슬러그")
  class Slug {

    @Test
    @DisplayName("소문자·숫자·홑하이픈 표기를 앞뒤 공백을 털어 받는다")
    void acceptsLowercaseKebab() {
      assertThat(CurationRequestValidator.slug("beginner-friendly")).isEqualTo("beginner-friendly");
      assertThat(CurationRequestValidator.slug("  season-2024-fall  "))
          .isEqualTo("season-2024-fall");
      assertThat(CurationRequestValidator.slug("a")).isEqualTo("a");
    }

    @Test
    @DisplayName("상한 길이까지는 받는다")
    void acceptsUpToTheLimit() {
      String atLimit = "a".repeat(CurationRequestValidator.SLUG_MAX_LENGTH);

      assertThat(CurationRequestValidator.slug(atLimit)).hasSize(60);
    }

    /** 대문자·밑줄은 조회·캐시 키를 두 표기로 갈라 놓는다 — 같은 섹션이 두 주소로 읽히는 상태를 만들지 않는다. */
    @Test
    @DisplayName("대문자·밑줄·연속 하이픈·양끝 하이픈·공백 섞임은 거절한다")
    void rejectsShapeViolations() {
      for (String raw :
          new String[] {
            "Beginner_Friendly",
            "beginner_friendly",
            "Beginner-Friendly",
            "beginner--friendly",
            "-beginner",
            "beginner-",
            "beginner friendly",
            "입문용",
            "beginner.friendly"
          }) {
        assertRejected(() -> CurationRequestValidator.slug(raw), "slug=%s".formatted(raw));
      }
    }

    @Test
    @DisplayName("없거나 비었거나 상한을 넘으면 거절한다")
    void rejectsMissingBlankOrOversized() {
      String overLimit = "a".repeat(CurationRequestValidator.SLUG_MAX_LENGTH + 1);

      assertRejected(() -> CurationRequestValidator.slug(null), "slug=null");
      assertRejected(() -> CurationRequestValidator.slug(""), "slug=빈 문자열");
      assertRejected(() -> CurationRequestValidator.slug("   "), "slug=공백뿐");
      assertRejected(() -> CurationRequestValidator.slug(overLimit), "slug=61자");
    }
  }

  @Nested
  @DisplayName("제목")
  class Title {

    /** 제목 ko가 없으면 목록·이력·감사가 전부 이름 없는 행을 그린다 — 유일한 필수 저작 값이다. */
    @Test
    @DisplayName("한국어는 필수다")
    void requiresKorean() {
      assertRejected(() -> section(SLUG, null), "title.ko=null");
      assertRejected(() -> section(SLUG, ""), "title.ko=빈 문자열");
      assertRejected(() -> section(SLUG, "   "), "title.ko=공백뿐");
    }

    @Test
    @DisplayName("한국어는 30자까지 받고 31자는 거절한다")
    void boundsKoreanAtThirty() {
      assertThat(section(SLUG, "가".repeat(30)).titleKo()).hasSize(30);

      assertRejected(() -> section(SLUG, "가".repeat(31)), "title.ko=31자");
    }

    /** 영문 상한이 한국어의 두 배인 것은 같은 뜻을 적는 데 드는 글자 수가 다르기 때문이다. */
    @Test
    @DisplayName("영문은 60자까지 받고 61자는 거절한다")
    void boundsEnglishAtSixty() {
      assertThat(
              CurationRequestValidator.sectionContent(
                      SLUG, TITLE_KO, "a".repeat(60), null, null, List.of())
                  .titleEn())
          .hasSize(60);

      assertRejected(
          () ->
              CurationRequestValidator.sectionContent(
                  SLUG, TITLE_KO, "a".repeat(61), null, null, List.of()),
          "title.en=61자");
    }

    @Test
    @DisplayName("앞뒤 공백을 털어 낸 값을 쓴다")
    void trimsSurroundingSpace() {
      SectionContent content =
          CurationRequestValidator.sectionContent(
              SLUG, "  입문용  ", "  Beginner  ", null, null, List.of());

      assertThat(content.titleKo()).isEqualTo("입문용");
      assertThat(content.titleEn()).isEqualTo("Beginner");
    }

    /** 공백만 든 영문 제목은 «저작됨»과 «미저작» 사이의 제3 상태다 — 번역 표의 not-blank 검사에도 걸린다. */
    @Test
    @DisplayName("영문이 없거나 공백뿐이면 미저작으로 접는다")
    void foldsBlankEnglishToUnauthored() {
      assertThat(
              CurationRequestValidator.sectionContent(SLUG, TITLE_KO, null, null, null, List.of())
                  .titleEn())
          .isNull();
      assertThat(
              CurationRequestValidator.sectionContent(SLUG, TITLE_KO, "   ", null, null, List.of())
                  .titleEn())
          .isNull();
    }
  }

  @Nested
  @DisplayName("부제")
  class Subtitle {

    @Test
    @DisplayName("두 언어 모두 선택이라 없으면 미저작이다")
    void isOptionalInBothLanguages() {
      SectionContent content = section(SLUG, TITLE_KO);

      assertThat(content.subtitleKo()).isNull();
      assertThat(content.subtitleEn()).isNull();
    }

    @Test
    @DisplayName("한국어는 60자까지 받고 61자는 거절한다")
    void boundsKoreanAtSixty() {
      assertThat(subtitle("가".repeat(60), null).subtitleKo()).hasSize(60);

      assertRejected(() -> subtitle("가".repeat(61), null), "subtitle.ko=61자");
    }

    @Test
    @DisplayName("영문은 120자까지 받고 121자는 거절한다")
    void boundsEnglishAtHundredTwenty() {
      assertThat(subtitle(null, "a".repeat(120)).subtitleEn()).hasSize(120);

      assertRejected(() -> subtitle(null, "a".repeat(121)), "subtitle.en=121자");
    }

    @Test
    @DisplayName("공백뿐이면 미저작으로 접는다")
    void foldsBlankToUnauthored() {
      SectionContent content = subtitle("   ", "  ");

      assertThat(content.subtitleKo()).isNull();
      assertThat(content.subtitleEn()).isNull();
    }

    private static SectionContent subtitle(String ko, String en) {
      return CurationRequestValidator.sectionContent(SLUG, TITLE_KO, null, ko, en, List.of());
    }
  }

  @Nested
  @DisplayName("추천 이유")
  class RecommendationReason {

    @Test
    @DisplayName("한국어는 50자까지 받고 51자는 거절한다")
    void boundsKoreanAtSeventy() {
      assertThat(reason("가".repeat(50), null).items().getFirst().reasonKo()).hasSize(50);

      assertRejected(() -> reason("가".repeat(51), null), "reason.ko=51자");
    }

    @Test
    @DisplayName("영문은 100자까지 받고 101자는 거절한다")
    void boundsEnglishAtHundredForty() {
      assertThat(reason(null, "a".repeat(100)).items().getFirst().reasonEn()).hasSize(100);

      assertRejected(() -> reason(null, "a".repeat(101)), "reason.en=101자");
    }

    @Test
    @DisplayName("공백뿐이면 미저작으로 접는다")
    void foldsBlankToUnauthored() {
      ItemContent item = reason("   ", "").items().getFirst();

      assertThat(item.reasonKo()).isNull();
      assertThat(item.reasonEn()).isNull();
    }

    private static SectionContent reason(String ko, String en) {
      return CurationRequestValidator.sectionContent(
          SLUG, TITLE_KO, null, null, null, List.of(new ItemInput(21L, ko, en)));
    }
  }

  @Nested
  @DisplayName("작품 구성")
  class Items {

    @Test
    @DisplayName("목록이 없으면 빈 구성이다")
    void treatsMissingListAsEmpty() {
      assertThat(
              CurationRequestValidator.sectionContent(SLUG, TITLE_KO, null, null, null, null)
                  .items())
          .isEmpty();
    }

    /** 순서 값을 따로 받지 않으므로 요청 배열이 유일한 순서 원천이다 — 여기서 뒤섞이면 되살릴 근거가 없다. */
    @Test
    @DisplayName("요청 배열 순서를 그대로 지킨다")
    void keepsRequestOrder() {
      SectionContent content = items(new ItemInput(7L, null, null), new ItemInput(3L, null, null));

      assertThat(content.items()).extracting(ItemContent::animeId).containsExactly(7L, 3L);
    }

    @Test
    @DisplayName("상한 20개까지는 받는다")
    void acceptsUpToTheLimit() {
      assertThat(items(inputs(CurationRequestValidator.MAX_ITEMS_PER_SECTION)).items()).hasSize(20);
    }

    /** 상한은 페이징 없는 조회를 계약으로 만드는 값이라, 21번째가 통과하면 응답 크기 계약이 함께 깨진다. */
    @Test
    @DisplayName("21개는 거절한다")
    void rejectsOverTheLimit() {
      List<ItemInput> tooMany = inputs(CurationRequestValidator.MAX_ITEMS_PER_SECTION + 1);

      assertRejected(() -> items(tooMany), "items=21개");
    }

    /** 표 유니크 제약이 최후 방어지만 거기 걸리면 슬러그가 제약 이름 매핑으로 돌아 나온다 — 여기서 먼저 끊는다. */
    @Test
    @DisplayName("한 섹션에 같은 작품이 두 번 오면 거절한다")
    void rejectsDuplicateAnime() {
      assertRejected(
          () -> items(new ItemInput(21L, null, null), new ItemInput(21L, "다른 이유", null)),
          "items=같은 작품 2행");
    }

    @Test
    @DisplayName("작품 식별자가 없거나 양수가 아니면 거절한다")
    void rejectsNonPositiveAnimeId() {
      assertRejected(() -> items(new ItemInput(null, null, null)), "animeId=null");
      assertRejected(() -> items(new ItemInput(0L, null, null)), "animeId=0");
      assertRejected(() -> items(new ItemInput(-1L, null, null)), "animeId=-1");
      assertRejected(() -> items((ItemInput) null), "items[0]=null");
    }

    private static SectionContent items(ItemInput... inputs) {
      return items(Arrays.asList(inputs));
    }

    private static SectionContent items(List<ItemInput> inputs) {
      return CurationRequestValidator.sectionContent(SLUG, TITLE_KO, null, null, null, inputs);
    }

    private static List<ItemInput> inputs(int count) {
      List<ItemInput> inputs = new ArrayList<>(count);
      for (int index = 1; index <= count; index++) {
        inputs.add(new ItemInput((long) index, null, null));
      }
      return inputs;
    }
  }

  @Nested
  @DisplayName("게시 여부 거르기")
  class Status {

    @Test
    @DisplayName("생략하면 거르지 않는다")
    void treatsMissingAsNoFilter() {
      assertThat(CurationRequestValidator.status(null)).isNull();
    }

    @Test
    @DisplayName("두 어휘는 그대로 받는다")
    void acceptsTheTwoWords() {
      assertThat(CurationRequestValidator.status("published")).isEqualTo("published");
      assertThat(CurationRequestValidator.status("  archived  ")).isEqualTo("archived");
    }

    /** 어휘 밖 값을 «거르지 않음»으로 접으면 화면이 잘못된 목록을 정상 결과로 그린다. */
    @Test
    @DisplayName("어휘 밖 값은 거절한다")
    void rejectsOutsideVocabulary() {
      for (String raw : new String[] {"x", "", "   ", "PUBLISHED", "draft"}) {
        assertRejected(() -> CurationRequestValidator.status(raw), "status=%s".formatted(raw));
      }
    }
  }

  @Nested
  @DisplayName("검색어")
  class Query {

    @Test
    @DisplayName("생략하면 거르지 않는다")
    void treatsMissingAsNoFilter() {
      assertThat(CurationRequestValidator.searchText(null)).isNull();
    }

    /** 대소문자 무시 부분일치라 소문자로 접어 내려보낸다 — 비교 잣대를 조회 쪽이 다시 정하지 않는다. */
    @Test
    @DisplayName("앞뒤 공백을 털고 소문자로 접는다")
    void trimsAndLowercases() {
      assertThat(CurationRequestValidator.searchText("  BeGinner  ")).isEqualTo("beginner");
    }

    @Test
    @DisplayName("상한 100자까지는 받는다")
    void acceptsUpToTheLimit() {
      String atLimit = "a".repeat(CurationRequestValidator.MAX_QUERY_LENGTH);

      assertThat(CurationRequestValidator.searchText(atLimit)).hasSize(100);
    }

    @Test
    @DisplayName("빈 값·공백뿐·101자는 거절한다")
    void rejectsBlankOrOversized() {
      String overLimit = "a".repeat(CurationRequestValidator.MAX_QUERY_LENGTH + 1);

      assertRejected(() -> CurationRequestValidator.searchText(""), "query=빈 문자열");
      assertRejected(() -> CurationRequestValidator.searchText("   "), "query=공백뿐");
      assertRejected(() -> CurationRequestValidator.searchText(overLimit), "query=101자");
    }
  }

  @Nested
  @DisplayName("게시 구성 목록")
  class PublishedSet {

    /** 빈 배열(전량 비우기)과 목록 자체의 부재는 다른 요청이다 — 후자는 형태 위반이다. */
    @Test
    @DisplayName("목록 자체가 없으면 거절한다")
    void rejectsMissingList() {
      assertRejected(() -> CurationRequestValidator.publishedSet(null), "sectionIds=null");
    }

    @Test
    @DisplayName("빈 배열은 전량 비우기라 통과한다")
    void acceptsEmptyAsClearAll() {
      assertThat(CurationRequestValidator.publishedSet(List.of())).isEmpty();
    }

    @Test
    @DisplayName("배열 순서를 그대로 지킨다")
    void keepsRequestOrder() {
      assertThat(CurationRequestValidator.publishedSet(List.of(9L, 2L, 5L)))
          .containsExactly(9L, 2L, 5L);
    }

    @Test
    @DisplayName("상한 20건까지는 받는다")
    void acceptsUpToTheLimit() {
      assertThat(CurationRequestValidator.publishedSet(ids(CurationRequestValidator.MAX_SECTIONS)))
          .hasSize(20);
    }

    @Test
    @DisplayName("21건은 거절한다")
    void rejectsOverTheLimit() {
      List<Long> tooMany = ids(CurationRequestValidator.MAX_SECTIONS + 1);

      assertRejected(() -> CurationRequestValidator.publishedSet(tooMany), "sectionIds=21건");
    }

    /** 같은 섹션이 두 자리를 차지하면 게시 순서가 두 값이 된다 — 부분 적용 없이 통째로 거절한다. */
    @Test
    @DisplayName("중복 식별자는 거절한다")
    void rejectsDuplicates() {
      assertRejected(
          () -> CurationRequestValidator.publishedSet(List.of(3L, 1L, 3L)), "sectionIds=중복");
    }

    @Test
    @DisplayName("없거나 양수가 아닌 식별자는 거절한다")
    void rejectsNonPositive() {
      assertRejected(
          () -> CurationRequestValidator.publishedSet(Arrays.asList(1L, null)),
          "sectionIds=null 원소");
      assertRejected(() -> CurationRequestValidator.publishedSet(List.of(0L)), "sectionIds=0");
      assertRejected(() -> CurationRequestValidator.publishedSet(List.of(-2L)), "sectionIds=-2");
    }

    private static List<Long> ids(int count) {
      List<Long> ids = new ArrayList<>(count);
      for (int index = 1; index <= count; index++) {
        ids.add((long) index);
      }
      return ids;
    }
  }

  private static SectionContent section(String slug, String titleKo) {
    return CurationRequestValidator.sectionContent(slug, titleKo, null, null, null, List.of());
  }

  private static void assertRejected(ThrowingCallable callable, String description) {
    assertThatThrownBy(callable)
        .as(description)
        .isInstanceOf(CurationException.class)
        .extracting(exception -> ((CurationException) exception).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }
}
