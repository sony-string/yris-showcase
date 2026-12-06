package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.NameRevealHoldRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.RebuildPendingFlagRow;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 다시 볼 뷰 판정 — 대표 판이 사람 수정본이고, 공개 회차 기록에 잡혔거나(까닭 reveal·both) 잡이 지금 대표 판을 붙든 채 남긴 뷰다.
 *
 * <p>붙듦만 있는 뷰는 다시 만들어질 뷰가 아니므로 까닭이 없다.
 */
class RebuildMarksTest {

  @Test
  @DisplayName("기록도 붙듦도 없으면 까닭 없음·다시 볼 뷰 아님")
  void nothingMarksNothing() {
    assertThat(RebuildMarks.of(null, List.of())).isEqualTo(new RebuildMarks(null, false));
  }

  @Test
  @DisplayName("사람 수정본 대표의 공개 회차 기록(reveal·both)은 다시 볼 뷰, 사실 기록만이거나 기계 판 대표면 아니다")
  void revealRecordOverHumanEditMarksRevisit() {
    assertThat(RebuildMarks.of(flag("reveal", true), List.of()))
        .isEqualTo(new RebuildMarks("reveal", true));
    assertThat(RebuildMarks.of(flag("both", true), List.of()))
        .isEqualTo(new RebuildMarks("both", true));
    assertThat(RebuildMarks.of(flag("fact", true), List.of()))
        .isEqualTo(new RebuildMarks("fact", false));
    assertThat(RebuildMarks.of(flag("reveal", false), List.of()))
        .isEqualTo(new RebuildMarks("reveal", false));
  }

  @Test
  @DisplayName("붙든 판이 지금 대표이고 사람 수정본이면 다시 볼 뷰 — 까닭은 없다")
  void liveHoldMarksRevisitWithoutOrigin() {
    assertThat(RebuildMarks.of(null, List.of(hold(3, 3, true))))
        .isEqualTo(new RebuildMarks(null, true));
  }

  @Test
  @DisplayName("붙듦에 사실 기록이 겹치면 까닭은 사실 교정이고 다시 볼 뷰다")
  void liveHoldWithFactRecordKeepsTheFactOrigin() {
    assertThat(RebuildMarks.of(flag("fact", true), List.of(hold(3, 3, true))))
        .isEqualTo(new RebuildMarks("fact", true));
  }

  @Test
  @DisplayName("대표가 옮겨 간 낡은 붙듦·뷰가 사라진 붙듦은 켜지 않고, 같은 뷰의 다른 붙듦이 지금 대표면 켠다")
  void staleHoldsDoNotMarkRevisit() {
    assertThat(RebuildMarks.of(null, List.of(hold(3, 4, false))).revisitView()).isFalse();
    assertThat(RebuildMarks.of(null, List.of(hold(3, null, false))).revisitView()).isFalse();
    assertThat(RebuildMarks.of(null, List.of(hold(3, 3, false))).revisitView()).isFalse();
    assertThat(RebuildMarks.of(null, List.of(hold(2, 4, true), hold(4, 4, true))).revisitView())
        .isTrue();
  }

  private static RebuildPendingFlagRow flag(String origin, boolean adminEdited) {
    return new RebuildPendingFlagRow() {
      @Override
      public String getLang() {
        return "en";
      }

      @Override
      public String getBlockType() {
        return "timeline";
      }

      @Override
      public Instant getRecordedAt() {
        return Instant.parse("2026-10-21T03:00:00Z");
      }

      @Override
      public String getOrigin() {
        return origin;
      }

      @Override
      public Boolean getAdminEdited() {
        return adminEdited;
      }
    };
  }

  private static NameRevealHoldRow hold(
      Integer heldVersion, Integer activeVersion, boolean adminEdited) {
    return new NameRevealHoldRow() {
      @Override
      public String getLang() {
        return "en";
      }

      @Override
      public String getBlockType() {
        return "timeline";
      }

      @Override
      public Integer getHeldVersion() {
        return heldVersion;
      }

      @Override
      public Integer getActiveVersion() {
        return activeVersion;
      }

      @Override
      public Boolean getAdminEdited() {
        return adminEdited;
      }
    };
  }
}
