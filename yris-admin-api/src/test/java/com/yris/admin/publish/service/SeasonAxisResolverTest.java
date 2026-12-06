package com.yris.admin.publish.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.PublishContractGateway.SeasonAxisRow;
import com.yris.admin.publish.service.SeasonAxisResolver.Coordinate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 시즌 정합 검사 5종과 좌표 환산(ARCH-FDH-146 §6 D-3).
 *
 * <p>이 판정은 순수 함수라 DB가 없어도 전부 확인된다 — 오히려 여기서 봐야 <strong>검사 순서</strong>를 케이스별로 갈라 볼 수 있다. 순서가 곧
 * {@code detail}에 실리는 항목을 정하므로 순서 자체가 계약이다.
 *
 * <p>계약 표면의 등급이 「참고」라 이 검사가 통과선 역할을 한다. 통과하지 못한 작품은 <strong>통째로</strong> 거부되고, 절반만 들어간 상태는 만들어지지
 * 않는다.
 */
class SeasonAxisResolverTest {

  @Nested
  @DisplayName("검사 5종")
  class Checks {

    /** 검사 ① — 시즌 보간에 실패한 회차 묶음. 그 행을 버리면 시즌 합과 회차 합의 차이를 볼 자리가 사라진다. */
    @Test
    @DisplayName("① 시즌 미확보 묶음이 있으면 거부한다")
    void rejectsUnassignedSeason() {
      List<SeasonAxisRow> rows =
          List.of(season(1, 3, 1, 3, 1, 3), new SeasonAxisRow(null, 2, null, null, 4, 5, 0));

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 5)))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 1")
          .hasMessageContaining("season=null");
    }

    /** 검사 ② — 시즌 안에서 자리를 못 잡은 회차. 그 시즌 표기가 통산 구간으로만 성립한다. */
    @Test
    @DisplayName("② 시즌 좌표 폴백이 있으면 거부한다")
    void rejectsSeasonFallback() {
      List<SeasonAxisRow> rows = List.of(new SeasonAxisRow(1, 3, 1, 3, 1, 3, 2));

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 3)))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 2")
          .hasMessageContaining("season=1");
    }

    /** 검사 ③ — 통산 구간의 폭과 회차 수가 다르면 구간에 구멍이 있다. */
    @Test
    @DisplayName("③ 통산 구간에 구멍이 있으면 거부한다")
    void rejectsOrdinalGap() {
      List<SeasonAxisRow> rows = List.of(season(1, 3, 1, 3, 1, 5));

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 3)))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 3");
    }

    /** 검사 ④ — 시즌 내 번호 폭이 회차 수와 다르면 시즌 안에서 번호가 비거나 겹친다. */
    @Test
    @DisplayName("④ 시즌 내 번호 폭이 회차 수와 다르면 거부한다")
    void rejectsInSeasonSpanMismatch() {
      List<SeasonAxisRow> rows = List.of(season(1, 3, 1, 5, 1, 3));

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 3)))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 4");
    }

    /** 검사 ⑤ — 구간이 겹치면 한 통산 회차가 두 시즌에 속한다. */
    @Test
    @DisplayName("⑤ 시즌 구간이 겹치면 거부한다")
    void rejectsOverlappingSpans() {
      List<SeasonAxisRow> rows = List.of(season(1, 5, 1, 5, 1, 5), season(2, 5, 1, 5, 4, 8));

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 8)))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 5")
          .hasMessageContaining("overlaps");
    }

    /** 검사 ⑤ — 적재 대상 회차가 구간 밖이면 갈 곳이 없다. */
    @Test
    @DisplayName("⑤ 적재 대상 회차가 구간 밖이면 거부한다")
    void rejectsOrdinalOutsideEverySpan() {
      List<SeasonAxisRow> rows = List.of(season(1, 3, 1, 3, 1, 3));

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 4)))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 5");
    }

    /** 검사 ⑤ — 구간이 덮는 회차 수와 적재 대상 수가 다르면 아무도 안 쓰는 자리가 남는다. */
    @Test
    @DisplayName("⑤ 구간 합집합과 적재 대상 집합이 다르면 거부한다")
    void rejectsCoverageMismatch() {
      List<SeasonAxisRow> rows = List.of(season(1, 5, 1, 5, 1, 5));
      SequencedSet<Integer> partial = new LinkedHashSet<>(List.of(1, 2, 3));

      assertThatThrownBy(() -> resolve(rows, partial))
          .isInstanceOf(PublishException.class)
          .hasMessageContaining("check 5");
    }

    /**
     * 케이스 32 — <strong>첫 위반에서 멈춘다</strong>. 순서가 곧 {@code detail}에 실리는 항목을 정한다.
     *
     * <p>①과 ③을 동시에 어긴 입력에 ①만 실리는 것이 계약이다. 순서를 바꾸면 같은 입력에 다른 {@code detail}이 나가고, 화면이 안내하는 다음 행동도 함께
     * 바뀐다.
     */
    @Test
    @DisplayName("여러 검사를 동시에 어겨도 첫 위반만 실린다")
    void stopsAtTheFirstViolation() {
      List<SeasonAxisRow> rows =
          List.of(
              new SeasonAxisRow(null, 2, null, null, 4, 5, 0), // ① 위반
              season(1, 3, 1, 3, 1, 9)); // ③ 위반(구간 폭 9 ≠ 3)

      assertThatThrownBy(() -> resolve(rows, ordinals(1, 5)))
          .hasMessageContaining("check 1")
          .hasMessageNotContaining("check 3");
    }

    /** 거절은 전부 같은 슬러그다 — 어느 검사가 걸렸는지는 {@code detail}이 말한다. */
    @Test
    @DisplayName("거절 슬러그는 season-axis-unresolved 하나다")
    void everyRejectionUsesOneSlug() {
      List<SeasonAxisRow> rows = List.of(new SeasonAxisRow(1, 3, 1, 3, 1, 3, 2));

      PublishException failure =
          org.assertj.core.api.Assertions.catchThrowableOfType(
              PublishException.class, () -> resolve(rows, ordinals(1, 3)));

      assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SEASON_AXIS_UNRESOLVED);
    }
  }

  @Nested
  @DisplayName("좌표 환산")
  class Conversion {

    /** 시즌 하나뿐인 작품 — 통산과 시즌 내 번호가 같다. */
    @Test
    @DisplayName("시즌이 하나면 통산 번호가 그대로 시즌 내 번호다")
    void singleSeasonMapsIdentically() {
      SeasonAxisResolver.SeasonAxis axis =
          resolve(List.of(season(1, 12, 1, 12, 1, 12)), ordinals(1, 12));

      assertThat(axis.coordinateOf(1)).contains(new Coordinate(1, 1));
      assertThat(axis.coordinateOf(12)).contains(new Coordinate(1, 12));
    }

    /** 시즌 둘 — 두 번째 시즌은 시즌 내 번호가 1부터 다시 센다. */
    @Test
    @DisplayName("시즌 경계를 넘으면 시즌 내 번호가 다시 센다")
    void secondSeasonRestartsInSeasonNumbering() {
      SeasonAxisResolver.SeasonAxis axis =
          resolve(
              List.of(season(1, 12, 1, 12, 1, 12), season(2, 5, 1, 5, 13, 17)), ordinals(1, 17));

      assertThat(axis.coordinateOf(12)).contains(new Coordinate(1, 12));
      assertThat(axis.coordinateOf(13)).contains(new Coordinate(2, 1));
      assertThat(axis.coordinateOf(17)).contains(new Coordinate(2, 5));
    }

    /** 시즌 내 번호가 1부터 시작하지 않는 구간 — 특별편이 앞에 낀 시즌의 모습이다. */
    @Test
    @DisplayName("시즌 내 번호가 1이 아닌 구간도 시작값을 기준으로 센다")
    void offsetInSeasonNumberingIsRespected() {
      SeasonAxisResolver.SeasonAxis axis =
          resolve(List.of(season(1, 4, 2, 5, 1, 4)), ordinals(1, 4));

      assertThat(axis.coordinateOf(1)).contains(new Coordinate(1, 2));
      assertThat(axis.coordinateOf(4)).contains(new Coordinate(1, 5));
    }

    /**
     * 구간 밖 회차는 <strong>예외가 아니라 «없음»</strong>이다.
     *
     * <p>적재 대상은 검사 ⑤가 이미 걸렀지만 <em>이미 저장된</em> 회차는 그 모수가 아니다. 그 경우를 예외로 두면 통산 번호 충돌이 500으로 나간다.
     */
    @Test
    @DisplayName("구간 밖 회차의 좌표는 비어 있다")
    void coordinateOutsideEverySpanIsEmpty() {
      SeasonAxisResolver.SeasonAxis axis =
          resolve(List.of(season(1, 3, 1, 3, 1, 3)), ordinals(1, 3));

      assertThat(axis.coordinateOf(9)).isEmpty();
    }

    /** 회차가 하나도 없는 작품 — 검사도 환산도 성립한다. 시각만 찍히고 적재분이 0인 정상 상태다. */
    @Test
    @DisplayName("수집분이 0건이면 검사를 통과하고 적재할 것도 없다")
    void emptyCollectionPasses() {
      assertThat(resolve(List.of(), new LinkedHashSet<Integer>())).isNotNull();
    }
  }

  private static SeasonAxisResolver.SeasonAxis resolve(
      List<SeasonAxisRow> rows, SequencedSet<Integer> ordinals) {
    return SeasonAxisResolver.resolve(rows, ordinals);
  }

  /** 정상 구간 한 줄 — 시즌 폴백 0건. */
  private static SeasonAxisRow season(
      int season,
      int episodeCount,
      int firstInSeasonNo,
      int lastInSeasonNo,
      int firstOrdinal,
      int lastOrdinal) {
    return new SeasonAxisRow(
        season, episodeCount, firstInSeasonNo, lastInSeasonNo, firstOrdinal, lastOrdinal, 0);
  }

  private static SequencedSet<Integer> ordinals(int from, int to) {
    return IntStream.rangeClosed(from, to)
        .boxed()
        .collect(LinkedHashSet::new, LinkedHashSet::add, LinkedHashSet::addAll);
  }
}
