package com.yris.admin.dashboard.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.dashboard.exception.DashboardException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 조회 파라미터 검증의 경계값.
 *
 * <p>거절이 아니라 <strong>거절의 종류</strong>까지 본다. 셋 다 같은 슬러그로 접히기로 한 계약이라, 하나가 다른 슬러그로 새면 화면이 그 사유만 표시하지
 * 못하고 조용히 일반 오류 문구를 그린다.
 */
class DashboardQueryValidatorTest {

  @Nested
  @DisplayName("페이지 번호")
  class Page {

    @Test
    @DisplayName("생략하면 첫 페이지다")
    void defaultsToFirstPage() {
      assertThat(DashboardQueryValidator.page(null)).isEqualTo(1);
      assertThat(DashboardQueryValidator.page("")).isEqualTo(1);
    }

    @Test
    @DisplayName("양의 정수를 그대로 받는다")
    void acceptsPositiveIntegers() {
      assertThat(DashboardQueryValidator.page("1")).isEqualTo(1);
      assertThat(DashboardQueryValidator.page("42")).isEqualTo(42);
    }

    /** 범위 밖 페이지는 형식 위반이 아니라 빈 목록이므로, 여기서 막는 것은 형식뿐이다. */
    @Test
    @DisplayName("0·음수·비정수는 거절한다")
    void rejectsNonPositiveOrNonInteger() {
      for (String raw : new String[] {"0", "-1", "abc", "1.5", "9999999999999"}) {
        assertThatThrownBy(() -> DashboardQueryValidator.page(raw))
            .as("page=%s", raw)
            .isInstanceOf(DashboardException.class)
            .extracting(exception -> ((DashboardException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY);
      }
    }
  }

  @Nested
  @DisplayName("페이지 크기")
  class Size {

    @Test
    @DisplayName("생략하면 기본값이고 같은 값은 그대로 받는다")
    void acceptsOnlyTheDefault() {
      assertThat(DashboardQueryValidator.size(null)).isEqualTo(10);
      assertThat(DashboardQueryValidator.size("10")).isEqualTo(10);
    }

    /** 화면에 크기 조절 수단이 없으므로 넓히는 것은 나중에 가산 변경으로 한다. */
    @Test
    @DisplayName("다른 값은 거절한다")
    void rejectsOtherSizes() {
      for (String raw : new String[] {"20", "1", "0", "ten"}) {
        assertThatThrownBy(() -> DashboardQueryValidator.size(raw))
            .as("size=%s", raw)
            .isInstanceOf(DashboardException.class)
            .extracting(exception -> ((DashboardException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY);
      }
    }
  }

  @Nested
  @DisplayName("검색어")
  class Query {

    @Test
    @DisplayName("앞뒤 공백을 털어 낸 값을 쓴다")
    void trimsSurroundingSpace() {
      assertThat(DashboardQueryValidator.searchText("  spy  ")).isEqualTo("spy");
    }

    @Test
    @DisplayName("상한 길이까지는 받는다")
    void acceptsUpToTheLimit() {
      assertThat(DashboardQueryValidator.searchText("a".repeat(100))).hasSize(100);
    }

    /** 공백만 든 검색어는 «검색어 없음»과 같다 — 서버가 답할 수 있는 질문이 아니다. */
    @Test
    @DisplayName("빈 값·공백뿐·상한 초과는 거절한다")
    void rejectsBlankOrOversized() {
      for (String raw : new String[] {null, "", "   ", "a".repeat(101)}) {
        assertThatThrownBy(() -> DashboardQueryValidator.searchText(raw))
            .isInstanceOf(DashboardException.class)
            .extracting(exception -> ((DashboardException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_QUERY);
      }
    }
  }
}
