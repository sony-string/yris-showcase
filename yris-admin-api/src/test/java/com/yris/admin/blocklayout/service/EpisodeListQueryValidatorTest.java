package com.yris.admin.blocklayout.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.common.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 어드민 회차 목록의 조회 파라미터 경계값.
 *
 * <p>범위 밖 페이지와 그 작품에 없는 회차 번호는 <strong>형식 위반이 아니다</strong> — 둘 다 빈 목록과 실제 전체 건수로 답하는 정상 응답이라 여기서 막지
 * 않는다. 이 검증이 지는 것은 형식과 허용 범위뿐이다.
 */
class EpisodeListQueryValidatorTest {

  @Nested
  @DisplayName("페이지 번호")
  class Page {

    @Test
    @DisplayName("생략하면 첫 페이지다")
    void defaultsToFirstPage() {
      assertThat(EpisodeListQueryValidator.page(null)).isEqualTo(1);
      assertThat(EpisodeListQueryValidator.page(" ")).isEqualTo(1);
    }

    @Test
    @DisplayName("범위를 넘는 번호도 형식만 맞으면 받는다")
    void acceptsOutOfRangePages() {
      assertThat(EpisodeListQueryValidator.page("99")).isEqualTo(99);
    }

    @Test
    @DisplayName("0·음수·비정수는 400 invalid-request다")
    void rejectsNonPositiveOrNonInteger() {
      for (String raw : new String[] {"0", "-1", "abc", "1.5"}) {
        assertThatThrownBy(() -> EpisodeListQueryValidator.page(raw))
            .as("page=%s", raw)
            .isInstanceOf(BlockLayoutException.class)
            .extracting(exception -> ((BlockLayoutException) exception).getErrorCode())
            .isEqualTo(ErrorCode.INVALID_REQUEST);
      }
    }
  }

  @Nested
  @DisplayName("페이지 크기")
  class Size {

    @Test
    @DisplayName("생략하면 기본값이고 1~200을 받는다")
    void acceptsWithinRange() {
      assertThat(EpisodeListQueryValidator.size(null)).isEqualTo(100);
      assertThat(EpisodeListQueryValidator.size("1")).isEqualTo(1);
      assertThat(EpisodeListQueryValidator.size("200")).isEqualTo(200);
    }

    /** 상한이 없으면 회차가 천 단위인 작품에서 한 요청이 목록 전량을 만든다. */
    @Test
    @DisplayName("0 이하와 상한 초과는 거절한다")
    void rejectsOutOfRange() {
      for (String raw : new String[] {"0", "-1", "201", "abc"}) {
        assertThatThrownBy(() -> EpisodeListQueryValidator.size(raw))
            .as("size=%s", raw)
            .isInstanceOf(BlockLayoutException.class);
      }
    }
  }

  @Nested
  @DisplayName("시즌 필터와 회차 번호 점프")
  class OptionalFilters {

    @Test
    @DisplayName("생략하면 없는 것이다 — 전 시즌·점프 없음")
    void absentMeansUnset() {
      assertThat(EpisodeListQueryValidator.season(null)).isNull();
      assertThat(EpisodeListQueryValidator.startAbsolute("")).isNull();
    }

    @Test
    @DisplayName("1 이상의 정수를 받는다")
    void acceptsPositiveIntegers() {
      assertThat(EpisodeListQueryValidator.season("4")).isEqualTo(4);
      assertThat(EpisodeListQueryValidator.startAbsolute("742")).isEqualTo(742);
    }

    @Test
    @DisplayName("0 이하와 비정수는 거절한다")
    void rejectsNonPositiveOrNonInteger() {
      for (String raw : new String[] {"0", "-3", "x"}) {
        assertThatThrownBy(() -> EpisodeListQueryValidator.season(raw))
            .as("season=%s", raw)
            .isInstanceOf(BlockLayoutException.class);
        assertThatThrownBy(() -> EpisodeListQueryValidator.startAbsolute(raw))
            .as("startAbsolute=%s", raw)
            .isInstanceOf(BlockLayoutException.class);
      }
    }
  }
}
