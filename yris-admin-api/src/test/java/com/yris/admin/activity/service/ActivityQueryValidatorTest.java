package com.yris.admin.activity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.activity.exception.ActivityException;
import com.yris.admin.common.exception.ErrorCode;
import java.time.Instant;
import org.assertj.core.api.ThrowingConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 조회 파라미터 검증의 경계값(SPEC 케이스 8 · 10 역전 · 13).
 *
 * <p>거절이 아니라 <strong>거절의 종류</strong>까지 본다. 전부 {@code invalid-request} 하나로 접히기로 한 계약이라, 하나가 다른 슬러그로
 * 새면 화면이 그 사유만 표시하지 못하고 조용히 일반 오류 문구를 그린다.
 */
class ActivityQueryValidatorTest {

  private static final ThrowingConsumer<Throwable> INVALID_REQUEST =
      exception ->
          assertThat(exception)
              .isInstanceOf(ActivityException.class)
              .extracting(thrown -> ((ActivityException) thrown).getErrorCode())
              .isEqualTo(ErrorCode.INVALID_REQUEST);

  @Nested
  @DisplayName("작품 식별자")
  class AnimeId {

    @Test
    @DisplayName("양수는 그대로, 0·음수는 거절한다")
    void requiresPositive() {
      assertThat(ActivityQueryValidator.animeId(21L)).isEqualTo(21L);
      assertThatThrownBy(() -> ActivityQueryValidator.animeId(0L)).satisfies(INVALID_REQUEST);
      assertThatThrownBy(() -> ActivityQueryValidator.animeId(-1L)).satisfies(INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("갈래")
  class Group {

    @Test
    @DisplayName("생략·공백이면 걸지 않는다")
    void defaultsToNoGroup() {
      assertThat(ActivityQueryValidator.group(null)).isNull();
      assertThat(ActivityQueryValidator.group("  ")).isNull();
    }

    @Test
    @DisplayName("슬러그 7값을 앞뒤 공백을 걷고 받는다")
    void acceptsEverySlug() {
      for (CommandGroup group : CommandGroup.values()) {
        assertThat(ActivityQueryValidator.group(" " + group.slug() + " ")).isEqualTo(group);
      }
    }

    /** 케이스 8 — 모르는 갈래는 거절이다. 조용히 「전체」로 접으면 화면이 좁혔다고 믿는 목록이 전량이 된다. */
    @Test
    @DisplayName("모르는 슬러그는 400 invalid-request다")
    void rejectsUnknownSlug() {
      assertThatThrownBy(() -> ActivityQueryValidator.group("foo")).satisfies(INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("전이 갈래")
  class TransitionGroupSlug {

    @Test
    @DisplayName("생략·공백이면 걸지 않고, 슬러그 4값을 앞뒤 공백을 걷고 받는다")
    void acceptsEverySlug() {
      assertThat(ActivityQueryValidator.transitionGroup(null)).isNull();
      assertThat(ActivityQueryValidator.transitionGroup(" ")).isNull();
      for (TransitionGroup group : TransitionGroup.values()) {
        assertThat(ActivityQueryValidator.transitionGroup(" " + group.slug() + " "))
            .isEqualTo(group);
      }
    }

    /** 케이스 5 — 명령 갈래 슬러그도 여기서는 모르는 값이다. 두 목록의 어휘가 다르다. */
    @Test
    @DisplayName("모르는 슬러그·명령 갈래 슬러그는 400 invalid-request다")
    void rejectsUnknownSlug() {
      assertThatThrownBy(() -> ActivityQueryValidator.transitionGroup("foo"))
          .satisfies(INVALID_REQUEST);
      assertThatThrownBy(() -> ActivityQueryValidator.transitionGroup("glossary"))
          .satisfies(INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("적재자")
  class Actor {

    @Test
    @DisplayName("앞뒤 공백을 걷고, 비면 조건이 없다")
    void trimsToNull() {
      assertThat(ActivityQueryValidator.actor("  민우 ")).isEqualTo("민우");
      assertThat(ActivityQueryValidator.actor("   ")).isNull();
      assertThat(ActivityQueryValidator.actor(null)).isNull();
    }
  }

  @Nested
  @DisplayName("기간")
  class Period {

    @Test
    @DisplayName("ISO-8601 시각을 받고 생략하면 경계가 없다")
    void parsesInstants() {
      assertThat(ActivityQueryValidator.instant(null, "from")).isNull();
      assertThat(ActivityQueryValidator.instant("", "from")).isNull();
      assertThat(ActivityQueryValidator.instant("2026-08-01T15:00:00Z", "from"))
          .isEqualTo(Instant.parse("2026-08-01T15:00:00Z"));
      assertThat(ActivityQueryValidator.instant("2026-08-02T00:00:00+09:00", "to"))
          .isEqualTo(Instant.parse("2026-08-01T15:00:00Z"));
    }

    @Test
    @DisplayName("날짜만 온 값·형식 위반은 거절한다")
    void rejectsNonInstant() {
      assertThatThrownBy(() -> ActivityQueryValidator.instant("2026-08-01", "from"))
          .satisfies(INVALID_REQUEST);
      assertThatThrownBy(() -> ActivityQueryValidator.instant("yesterday", "to"))
          .satisfies(INVALID_REQUEST);
    }

    /** 케이스 10 역전 — 같거나 뒤집힌 구간은 답할 수 있는 질문이 아니다. */
    @Test
    @DisplayName("시작이 끝과 같거나 뒤면 거절하고, 한쪽만 있으면 통과한다")
    void requiresOrderedBounds() {
      Instant earlier = Instant.parse("2026-08-01T00:00:00Z");
      Instant later = Instant.parse("2026-08-05T00:00:00Z");

      assertThatCode(() -> ActivityQueryValidator.requireOrdered(earlier, later))
          .doesNotThrowAnyException();
      assertThatCode(() -> ActivityQueryValidator.requireOrdered(null, later))
          .doesNotThrowAnyException();
      assertThatCode(() -> ActivityQueryValidator.requireOrdered(earlier, null))
          .doesNotThrowAnyException();
      assertThatThrownBy(() -> ActivityQueryValidator.requireOrdered(later, earlier))
          .satisfies(INVALID_REQUEST);
      assertThatThrownBy(() -> ActivityQueryValidator.requireOrdered(earlier, earlier))
          .satisfies(INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("페이지 번호")
  class Page {

    @Test
    @DisplayName("생략하면 첫 페이지이고 양의 정수를 그대로 받는다")
    void defaultsAndAccepts() {
      assertThat(ActivityQueryValidator.page(null)).isEqualTo(1);
      assertThat(ActivityQueryValidator.page("")).isEqualTo(1);
      assertThat(ActivityQueryValidator.page("3")).isEqualTo(3);
    }

    /** 케이스 13 — 범위 밖 페이지는 빈 목록이므로, 여기서 막는 것은 형식뿐이다. */
    @Test
    @DisplayName("0·음수·비정수는 거절한다")
    void rejectsNonPositiveOrNonInteger() {
      for (String raw : new String[] {"0", "-1", "abc", "1.5", "9999999999999"}) {
        assertThatThrownBy(() -> ActivityQueryValidator.page(raw))
            .as("page=%s", raw)
            .satisfies(INVALID_REQUEST);
      }
    }
  }

  @Nested
  @DisplayName("페이지 크기")
  class Size {

    @Test
    @DisplayName("생략하면 20이고 같은 값은 그대로 받는다")
    void acceptsOnlyTheDefault() {
      assertThat(ActivityQueryValidator.size(null)).isEqualTo(20);
      assertThat(ActivityQueryValidator.size("20")).isEqualTo(20);
    }

    /** 케이스 13 — 화면에 크기 조절 수단이 없으므로 넓히는 것은 나중에 가산 변경으로 한다. */
    @Test
    @DisplayName("다른 값은 거절한다")
    void rejectsOtherSizes() {
      for (String raw : new String[] {"50", "10", "0", "ten"}) {
        assertThatThrownBy(() -> ActivityQueryValidator.size(raw))
            .as("size=%s", raw)
            .satisfies(INVALID_REQUEST);
      }
    }
  }
}
