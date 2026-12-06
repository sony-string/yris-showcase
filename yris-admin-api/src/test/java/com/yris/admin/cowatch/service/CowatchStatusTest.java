package com.yris.admin.cowatch.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.asset.AssetUrlAssembler;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.crossdb.cowatch.entity.CollectStage;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisodeLink.Media;
import com.yris.admin.crossdb.cowatch.entity.CowatchOttTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitleOttStatus;
import com.yris.admin.crossdb.cowatch.entity.FoundBy;
import com.yris.admin.crossdb.cowatch.entity.LinkSource;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import com.yris.admin.crossdb.cowatch.entity.RuntimeSource;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.crossdb.cowatch.entity.TvingVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 상태 함수(SPEC-FDH-409-admin §5.4, LD-6) — 목록과 작품 조회가 같은 함수를 쓴다. 누락·실패는 붙은 OTT만 센다(SD-14). 넷플릭스 옛 케이스
 * 112~114·140은 새 산식으로 옮겼다(붙은 OTT 0개는 「미완」).
 */
class CowatchStatusTest {

  private static final Instant NOW = Instant.parse("2026-11-03T03:00:00Z");
  private static final long NETFLIX_REF = 7L;
  private static final long TVING_REF = 8L;

  private final CowatchTitleAssembler assembler =
      new CowatchTitleAssembler(new AssetUrlAssembler(""));

  @Test
  @DisplayName("케이스 112 — 붙은 OTT 상태 행에 오류가 있으면 링크가 다 차 있어도 FAILED, 작품 칸 넷플릭스 옛 오류는 읽지 않는다")
  void failureComesFirst() {
    List<CowatchEpisode> rows = rows(3);
    CowatchTitle title = title();
    assertThat(
            assembler
                .assemble(
                    title,
                    List.of(netflixTitle()),
                    rows,
                    netflixLinks(rows),
                    List.of(failed(Provider.NETFLIX)))
                .status())
        .isEqualTo("FAILED");

    title.collectFailed(CollectStage.NETFLIX, "netflix-changed", "stale", NOW, "admin-example");
    CowatchTitleResult legacy =
        assembler.assemble(title, List.of(netflixTitle()), rows, netflixLinks(rows), List.of());
    assertThat(legacy.status()).as("작품 칸은 TMDB만 읽는다").isEqualTo("OK");
    assertThat(legacy.lastError()).isNull();
  }

  @Test
  @DisplayName("케이스 113 — 링크 빔·러닝타임만 빔·사라짐·빠짐(링크 빔)은 모두 INCOMPLETE")
  void incompleteVariants() {
    List<CowatchEpisode> noLink = rows(2);
    List<CowatchEpisodeLink> noLinkLinks = netflixLinks(noLink.subList(0, 1));
    assertThat(netflixStatus(noLink, noLinkLinks)).isEqualTo("INCOMPLETE");

    List<CowatchEpisode> noRuntime = rows(2);
    noRuntime.get(1).changeRuntime(null, null);
    assertThat(netflixStatus(noRuntime, netflixLinks(noRuntime))).isEqualTo("INCOMPLETE");

    List<CowatchEpisode> gone = rows(2);
    List<CowatchEpisodeLink> goneLinks = netflixLinks(gone);
    goneLinks.get(1).markGone();
    assertThat(netflixStatus(gone, goneLinks)).isEqualTo("INCOMPLETE");

    List<CowatchEpisode> missingEmpty = rows(2);
    missingEmpty.get(1).markTmdbMissing(true);
    assertThat(netflixStatus(missingEmpty, netflixLinks(missingEmpty.subList(0, 1))))
        .isEqualTo("INCOMPLETE");
  }

  @Test
  @DisplayName("케이스 114 — 빠짐(링크 있음)·연결 0·붙은 OTT 있고 회차 0은 OK")
  void okVariants() {
    List<CowatchEpisode> missingLinked = rows(2);
    missingLinked.get(1).markTmdbMissing(true);
    assertThat(netflixStatus(missingLinked, netflixLinks(missingLinked))).isEqualTo("OK");
    List<CowatchEpisode> plain = rows(2);
    assertThat(netflixStatus(plain, netflixLinks(plain)))
        .as("우리 회차 연결은 상태에 들지 않는다")
        .isEqualTo("OK");
    assertThat(netflixStatus(List.of(), List.of())).isEqualTo("OK");
  }

  @Test
  @DisplayName(
      "A31 — TVING만 26/26 붙음은 OK·넷플릭스 {0,0,false,null}, 붙은 OTT 0개는 INCOMPLETE, TMDB 실패는 FAILED")
  void countsOnlyAttachedProviders() {
    List<CowatchEpisode> rows = rows(26);
    CowatchTitleResult tvingOnly =
        assembler.assemble(title(), List.of(tvingTitle()), rows, tvingLinks(rows), List.of());

    assertThat(tvingOnly.status()).isEqualTo("OK");
    CowatchTitleResult.OttStatus netflix = tvingOnly.ottStatus().get(0);
    assertThat(netflix.provider()).isEqualTo("NETFLIX");
    assertThat(netflix.titleCount()).isZero();
    assertThat(netflix.linkCount()).isZero();
    assertThat(netflix.missing()).isFalse();
    assertThat(netflix.lastError()).isNull();
    CowatchTitleResult.OttStatus tving = tvingOnly.ottStatus().get(1);
    assertThat(tving.provider()).isEqualTo("TVING");
    assertThat(tving.titleCount()).isEqualTo(1);
    assertThat(tving.linkCount()).isEqualTo(26);
    assertThat(tving.missing()).isFalse();

    assertThat(assembler.assemble(title(), List.of(), rows, List.of(), List.of()).status())
        .isEqualTo("INCOMPLETE");
    assertThat(assembler.assemble(title(), List.of(), List.of(), List.of(), List.of()).status())
        .as("회차 0개·OTT 0개인 새 작품도 미완")
        .isEqualTo("INCOMPLETE");

    CowatchTitle tmdbFailed = title();
    tmdbFailed.collectFailed(CollectStage.TMDB, "tmdb-unavailable", "down", NOW, "admin-example");
    CowatchTitleResult failed =
        assembler.assemble(tmdbFailed, List.of(tvingTitle()), rows, tvingLinks(rows), List.of());
    assertThat(failed.status()).isEqualTo("FAILED");
    assertThat(failed.lastError().stage()).isEqualTo("TMDB");
  }

  @Test
  @DisplayName("§5.4 — 안 붙은 OTT의 상태 행 오류는 세지 않는다, 붙은 OTT 오류는 {stage=OTT, at=last_error_at}")
  void ignoresErrorOfUnattachedProvider() {
    List<CowatchEpisode> rows = rows(2);
    CowatchTitleResult result =
        assembler.assemble(
            title(),
            List.of(tvingTitle()),
            rows,
            tvingLinks(rows),
            List.of(failed(Provider.NETFLIX), failed(Provider.TVING)));

    assertThat(result.ottStatus().get(0).lastError()).isNull();
    CowatchTitleResult.OttError tving = result.ottStatus().get(1).lastError();
    assertThat(tving.stage()).isEqualTo("TVING");
    assertThat(tving.code()).isEqualTo("tving-changed");
    assertThat(tving.at()).isEqualTo(NOW);
    assertThat(result.status()).isEqualTo("FAILED");
  }

  @Test
  @DisplayName("케이스 140 — 에셋 base가 비어 있으면 coverAssetUrl·bannerAssetUrl은 null")
  void omitsCoverUrlWithoutBase() {
    CowatchTitle title = title();
    title.changeCover("cowatch-cover/12/cover.0123456789abcdef.img");
    title.changeBanner("cowatch-cover/12/banner.fedcba9876543210.img");

    CowatchTitleResult withoutBase =
        assembler.assemble(title, List.of(), List.of(), List.of(), List.of());
    assertThat(withoutBase.coverAssetUrl()).isNull();
    assertThat(withoutBase.bannerAssetUrl()).isNull();
    CowatchTitleResult withBase =
        new CowatchTitleAssembler(new AssetUrlAssembler("https://asset.yris.live/"))
            .assemble(title, List.of(), List.of(), List.of(), List.of());
    assertThat(withBase.coverAssetUrl())
        .isEqualTo("https://asset.yris.live/cowatch-cover/12/cover.0123456789abcdef.img");
    assertThat(withBase.bannerAssetUrl())
        .isEqualTo("https://asset.yris.live/cowatch-cover/12/banner.fedcba9876543210.img");
  }

  @Test
  @DisplayName("사라진 회차는 linkSource null이고 netflixTitleId는 출처 값이다 — 옛 칸·links[] 둘 다(§3.3)")
  void masksGoneLinkSource() {
    List<CowatchEpisode> rows = rows(1);
    List<CowatchEpisodeLink> links = netflixLinks(rows);
    links.getFirst().markGone();

    CowatchTitleResult.Episode episode =
        assembler
            .assemble(title(), List.of(netflixTitle()), rows, links, List.of())
            .episodes()
            .getFirst();

    assertThat(episode.linkSource()).isNull();
    assertThat(episode.netflixTitleId()).isEqualTo(81_726_714L);
    assertThat(episode.goneVideoId()).isEqualTo(81_700_001L);
    CowatchTitleResult.Link link = episode.links().getFirst();
    assertThat(link.videoId()).isNull();
    assertThat(link.linkSource()).isNull();
    assertThat(link.goneVideoId()).isEqualTo("81700001");
    assertThat(link.titleId()).isEqualTo("81726714");
    assertThat(link.runtimeSec()).isNull();
  }

  private String netflixStatus(List<CowatchEpisode> rows, List<CowatchEpisodeLink> links) {
    return assembler.assemble(title(), List.of(netflixTitle()), rows, links, List.of()).status();
  }

  private static CowatchTitle title() {
    CowatchTitle title =
        CowatchTitle.collected(TitleKind.TV, 209_867L, "주술회전", null, 0, NOW, "admin-example");
    ReflectionTestUtils.setField(title, "id", 17L);
    return title;
  }

  private static CowatchOttTitle netflixTitle() {
    CowatchOttTitle netflix = CowatchOttTitle.netflix(17L, 81_726_714L, FoundBy.WIKIDATA, 1, false);
    ReflectionTestUtils.setField(netflix, "id", NETFLIX_REF);
    return netflix;
  }

  private static CowatchOttTitle tvingTitle() {
    CowatchOttTitle tving =
        CowatchOttTitle.tving(17L, "P001336142", TvingVersion.SUB, "T100003269", null, 1, false);
    ReflectionTestUtils.setField(tving, "id", TVING_REF);
    return tving;
  }

  private static CowatchTitleOttStatus failed(Provider provider) {
    CowatchTitleOttStatus status = BeanUtils.instantiateClass(CowatchTitleOttStatus.class);
    ReflectionTestUtils.setField(status, "cowatchTitleId", 17L);
    ReflectionTestUtils.setField(status, "provider", provider);
    ReflectionTestUtils.setField(status, "lastErrorStage", provider.name());
    ReflectionTestUtils.setField(
        status, "lastErrorCode", provider == Provider.TVING ? "tving-changed" : "netflix-changed");
    ReflectionTestUtils.setField(status, "lastErrorMessage", "reported by admin extension");
    ReflectionTestUtils.setField(status, "lastErrorAt", NOW);
    return status;
  }

  private static List<CowatchEpisode> rows(int count) {
    List<CowatchEpisode> rows = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      CowatchEpisode row = CowatchEpisode.fromTmdb(17L, 1, n, n, NOW);
      ReflectionTestUtils.setField(row, "id", 4126L + n);
      row.changeRuntime(1_560, RuntimeSource.TMDB);
      rows.add(row);
    }
    return rows;
  }

  private static List<CowatchEpisodeLink> netflixLinks(List<CowatchEpisode> rows) {
    List<CowatchEpisodeLink> links = new ArrayList<>();
    for (CowatchEpisode row : rows) {
      links.add(
          CowatchEpisodeLink.linked(
              row.getId(),
              Provider.NETFLIX,
              Long.toString(81_700_000L + row.getCumulativeNumber()),
              NETFLIX_REF,
              LinkSource.AUTO,
              Media.NONE,
              NOW));
    }
    return links;
  }

  private static List<CowatchEpisodeLink> tvingLinks(List<CowatchEpisode> rows) {
    List<CowatchEpisodeLink> links = new ArrayList<>();
    for (CowatchEpisode row : rows) {
      links.add(
          CowatchEpisodeLink.linked(
              row.getId(),
              Provider.TVING,
              "E0033000%02d".formatted(row.getCumulativeNumber()),
              TVING_REF,
              LinkSource.AUTO,
              new Media(1440, null, null),
              NOW));
    }
    return links;
  }
}
