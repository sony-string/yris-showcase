package com.yris.admin.enrichment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.enrichment.exception.EnrichmentException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 좁히기·쪽 파라미터의 판정(SPEC §3·§4 케이스 17~21).
 *
 * <p>통합 테스트는 그 판정이 응답으로 <strong>드러나는가</strong>를 보고, 여기서는 접힌 값이 <strong>무엇인가</strong>를 문자 단위로 고정한다 —
 * 기본값과 상한 접기는 응답의 쪽 크기 한 칸으로만 보이므로, 값이 하나 어긋나도 목록 자체는 그럴듯하게 선다.
 */
class EnrichmentQueryValidatorTest {

  @Nested
  @DisplayName("쪽 파라미터")
  class PageParameters {

    @Test
    @DisplayName("생략하면 첫 쪽과 기본 크기다")
    void appliesDefaults() {
      assertThat(EnrichmentQueryValidator.page(null)).isEqualTo(1);
      assertThat(EnrichmentQueryValidator.page("  ")).isEqualTo(1);
      assertThat(EnrichmentQueryValidator.size(null)).isEqualTo(20);
      assertThat(EnrichmentQueryValidator.size("")).isEqualTo(20);
    }

    /** 케이스 19 — 상한 초과는 거부가 아니라 접기다. 상한값 자체와 그 아래 값은 그대로 지난다. */
    @Test
    @DisplayName("상한을 넘는 쪽 크기는 50으로 접힌다")
    void foldsOversizedPageSize() {
      assertThat(EnrichmentQueryValidator.size("999")).isEqualTo(50);
      assertThat(EnrichmentQueryValidator.size("50")).isEqualTo(50);
      assertThat(EnrichmentQueryValidator.size("7")).isEqualTo(7);
    }

    /** 케이스 20 — 형식 위반 셋. 어긋난 파라미터와 원값이 진단 문면에 실린다. */
    @Test
    @DisplayName("비정수·1 미만은 invalid-query")
    void rejectsMalformedPaging() {
      assertThatThrownBy(() -> EnrichmentQueryValidator.page("0"))
          .isInstanceOf(EnrichmentException.class)
          .hasMessageContaining("page")
          .hasMessageContaining("'0'")
          .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_QUERY);
      assertThatThrownBy(() -> EnrichmentQueryValidator.page("abc"))
          .isInstanceOf(EnrichmentException.class);
      assertThatThrownBy(() -> EnrichmentQueryValidator.size("0"))
          .isInstanceOf(EnrichmentException.class);
    }

    /** 범위 밖 쪽은 여기서 막지 않는다 — 전체 건수는 요청마다 달라지는 값이다. */
    @Test
    @DisplayName("큰 쪽 번호는 형식 위반이 아니다")
    void allowsOutOfRangePage() {
      assertThat(EnrichmentQueryValidator.page("9999")).isEqualTo(9999);
    }
  }

  @Nested
  @DisplayName("좁히기 파라미터")
  class FilterParameters {

    @Test
    @DisplayName("회차 경계는 생략하면 열린 구간이다")
    void allowsOpenEpisodeRange() {
      assertThat(EnrichmentQueryValidator.episodeBoundary(null, "episodeFrom")).isNull();
      assertThat(EnrichmentQueryValidator.episodeBoundary("3", "episodeFrom")).isEqualTo(3);
    }

    @Test
    @DisplayName("회차 경계가 비정수·1 미만이면 invalid-query")
    void rejectsMalformedEpisodeBoundary() {
      for (String raw : List.of("0", "-1", "x")) {
        assertThatThrownBy(() -> EnrichmentQueryValidator.episodeBoundary(raw, "episodeTo"))
            .as(raw)
            .isInstanceOf(EnrichmentException.class)
            .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY);
      }
    }

    /** 케이스 18 — 구간 역순은 둘 다 실렸을 때만 검사한다. */
    @Test
    @DisplayName("시작이 끝보다 뒤면 invalid-query, 열린 구간은 검사 대상이 아니다")
    void rejectsReversedRangeOnly() {
      assertThatThrownBy(() -> EnrichmentQueryValidator.requireOrderedEpisodes(9, 2))
          .isInstanceOf(EnrichmentException.class)
          .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_QUERY);

      EnrichmentQueryValidator.requireOrderedEpisodes(3, 3);
      EnrichmentQueryValidator.requireOrderedEpisodes(9, null);
      EnrichmentQueryValidator.requireOrderedEpisodes(null, 2);
    }

    /** 블록 종류는 닫힌 목록으로 검증하지 않는다 — 미지값은 400이 아니라 0건으로 도착한다. */
    @Test
    @DisplayName("블록 종류는 공백만 접고 어휘를 검사하지 않는다")
    void foldsBlankBlockTypeOnly() {
      assertThat(EnrichmentQueryValidator.blockType(null)).isNull();
      assertThat(EnrichmentQueryValidator.blockType("   ")).isNull();
      assertThat(EnrichmentQueryValidator.blockType(" timeline ")).isEqualTo("timeline");
      assertThat(EnrichmentQueryValidator.blockType("eleventh-block")).isEqualTo("eleventh-block");
    }

    /** 케이스 16·17 — 조건 슬러그는 어휘 정본인 enum으로만 통과한다. */
    @Test
    @DisplayName("조건 슬러그 5종은 통과하고 그 밖은 invalid-query")
    void acceptsOnlyTheFiveConditionSlugs() {
      for (FailedCondition condition : FailedCondition.values()) {
        assertThat(EnrichmentQueryValidator.failedCondition(condition.slug()))
            .as(condition.slug())
            .isEqualTo(condition);
      }
      assertThat(EnrichmentQueryValidator.failedCondition(null)).isNull();

      assertThatThrownBy(() -> EnrichmentQueryValidator.failedCondition("bogus"))
          .isInstanceOf(EnrichmentException.class)
          .hasMessageContaining("'bogus'")
          .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_QUERY);
    }

    /** 어휘 자체가 계약이다 — 슬러그가 바뀌면 화면의 드롭다운이 조용히 0건을 받는다. */
    @Test
    @DisplayName("조건 슬러그 다섯의 문자열이 고정돼 있다")
    void pinsConditionSlugs() {
      assertThat(java.util.Arrays.stream(FailedCondition.values()).map(FailedCondition::slug))
          .containsExactly(
              "line-cite", "confidence", "no-forward-bleed", "harness", "no-new-entity");
    }
  }
}
