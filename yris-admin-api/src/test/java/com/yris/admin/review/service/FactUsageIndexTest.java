package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UnknownUseViewRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.UsageSummaryRow;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FactUsageIndexTest {

  private record UsageRow(
      String block,
      String foldKey,
      int episodeOrdinal,
      long viewCount,
      int firstBoundary,
      String useKinds)
      implements UsageSummaryRow {

    @Override
    public String getBlock() {
      return block;
    }

    @Override
    public String getFoldKey() {
      return foldKey;
    }

    @Override
    public int getEpisodeOrdinal() {
      return episodeOrdinal;
    }

    @Override
    public long getViewCount() {
      return viewCount;
    }

    @Override
    public int getFirstBoundary() {
      return firstBoundary;
    }

    @Override
    public String getUseKinds() {
      return useKinds;
    }
  }

  private record UnknownRow(String block, int boundary, String lang) implements UnknownUseViewRow {

    @Override
    public String getViewBlockType() {
      return block;
    }

    @Override
    public int getBoundaryN() {
      return boundary;
    }

    @Override
    public String getLang() {
      return lang;
    }

    @Override
    public String getViewStatus() {
      return "draft";
    }
  }

  @Test
  @DisplayName("사용처 요약은 블록·저장 키·회차가 모두 같은 행을 찾고, 같은 키가 둘이면 앞의 행이다")
  void summaryLookupMatchesBlockFoldKeyAndEpisode() {
    FactUsageIndex index =
        FactUsageIndex.of(
            List.of(
                new UsageRow("timeline", "k1", 3, 4, 5, "[\"card\"]"),
                new UsageRow("timeline", "k1", 3, 9, 9, "[\"later\"]"),
                new UsageRow("timeline", "k1", 4, 2, 6, "[]"),
                new UsageRow("clue-board", "k1", 3, 7, 3, "[]")),
            List.of());

    assertThat(index.summary("timeline", "k1", 3))
        .isEqualTo(new FactUsageIndex.Summary(4, 5, "[\"card\"]"));
    assertThat(index.summary("clue-board", "k1", 3).viewCount()).isEqualTo(7);
    assertThat(index.summary("timeline", "k2", 3)).isNull();
  }

  @Test
  @DisplayName("출처 미기록 뷰 수는 같은 블록·회차 이후 경계만 세고 경계·언어 쌍 중복은 한 번만 센다")
  void unknownViewCountCountsDistinctBoundaryLangPairsFromTheEpisode() {
    FactUsageIndex index =
        FactUsageIndex.of(
            List.of(),
            List.of(
                new UnknownRow("timeline", 2, "en"),
                new UnknownRow("timeline", 5, "en"),
                new UnknownRow("timeline", 5, "ko"),
                new UnknownRow("timeline", 5, "ko"),
                new UnknownRow("timeline", 9, "en"),
                new UnknownRow("world-memo", 7, "en")));

    assertThat(index.unknownViewCount("timeline", 1)).isEqualTo(4);
    assertThat(index.unknownViewCount("timeline", 5)).isEqualTo(3);
    assertThat(index.unknownViewCount("timeline", 6)).isEqualTo(1);
    assertThat(index.unknownViewCount("timeline", 10)).isZero();
    assertThat(index.unknownViewCount("world-memo", 7)).isEqualTo(1);
    assertThat(index.unknownViewCount("clue-board", 1)).isZero();
  }
}
