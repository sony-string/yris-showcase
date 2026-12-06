package com.yris.admin.publish.service;

import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository.EpisodeMetaRow;
import com.yris.admin.publish.dto.interdomain.command.PublishMetaCommand;
import com.yris.admin.publish.dto.interdomain.result.MetaPublishResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.MetaPublishWriter.AnimeTitles;
import com.yris.admin.publish.service.MetaPublishWriter.EpisodeTitles;
import com.yris.admin.publish.service.PublishContractGateway.SeasonAxisRow;
import com.yris.admin.publish.service.SeasonAxisResolver.SeasonAxis;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.SequencedSet;
import org.springframework.stereotype.Service;

/**
 * 메타 게시 — 파이프라인이 아는 시즌·회차·제목을 <strong>서빙 축에 옮긴다</strong>(FR-6·7).
 *
 * <p>순서가 계약이다: 검사 → 환산 → 적재 → 시각 갱신(ARCH-FDH-146 §9.1). 계약 표면 읽기는 적재 트랜잭션 <strong>밖</strong>에 둔다 —
 * 한 경계에 두 논리 DB를 넣으면 그 경계가 무엇을 지키는지가 거짓이 된다({@code cross-database.md} §4-4 규칙 1).
 *
 * <p><strong>이 실행은 더하기만 한다.</strong> 없던 시즌·회차만 세우고 기존 행은 하나도 UPDATE하지 않는다. 예외는 두 자리다 — 작품 제목의
 * <em>비어 있는</em> 언어 열, 그리고 적재 시각. 재실행이 안전한 것이 그 성질의 귀결이고, 그래서 실패 뒤 보정 장치를 두지 않는다.
 *
 * <p><strong>거부는 무흔적이다.</strong> 시즌 정합(D-3)이든 통산 번호(D-4)든 걸리면 작품 통째로 거부하고, 적재 트랜잭션이 아직 열리지 않았거나 통째로
 * 롤백되므로 행도 시각도 남지 않는다.
 *
 * <p>적재가 끝나면 그 작품의 가이드 페이지 캐시를 지운다. 회차 제목·번호가 가이드 페이지 첫 HTML의 이전·다음 회차 링크에 실린다.
 */
@Service
public class MetaPublishService {

  private final AnimeRepository animeRepository;
  private final PublishContractGateway contractGateway;
  private final MetaPublishWriter writer;
  private final GuidePageCache guidePageCache;
  private final Clock clock;

  public MetaPublishService(
      AnimeRepository animeRepository,
      PublishContractGateway contractGateway,
      MetaPublishWriter writer,
      GuidePageCache guidePageCache,
      Clock clock) {
    this.animeRepository = animeRepository;
    this.contractGateway = contractGateway;
    this.writer = writer;
    this.guidePageCache = guidePageCache;
    this.clock = clock;
  }

  /**
   * 그 작품의 수집분 전량을 서빙 축에 적재한다.
   *
   * @throws PublishException 작품이 없으면 {@code anime-not-found}, 시즌 정합 검사가 걸리면 {@code
   *     season-axis-unresolved}, 저장된 통산 번호가 어긋나면 {@code absolute-number-conflict}
   */
  public MetaPublishResult publish(PublishMetaCommand command) {
    long animeId = command.animeId();
    if (!animeRepository.existsById(animeId)) {
      throw PublishException.animeNotFound("anime %d does not exist".formatted(animeId));
    }

    Optional<AnimeMetaView> animeRow = contractGateway.findAnimeRow(animeId);
    List<EpisodeMetaRow> episodeRows = contractGateway.findEpisodeRows(animeId);
    List<SeasonAxisRow> axisRows = contractGateway.findSeasonAxis(animeId);

    SeasonAxis axis = SeasonAxisResolver.resolve(axisRows, ordinalsOf(episodeRows));
    Instant now = Instant.now(clock);
    MetaPublishResult result =
        writer.load(animeId, titlesOf(animeRow), episodesOf(episodeRows), axis, now);
    guidePageCache.invalidate(animeId);
    return result;
  }

  /** 적재 대상 통산 회차 — 조회가 오름차순이라 순서가 그대로 보존된다. */
  private static SequencedSet<Integer> ordinalsOf(List<EpisodeMetaRow> rows) {
    SequencedSet<Integer> ordinals = new LinkedHashSet<>();
    for (EpisodeMetaRow row : rows) {
      ordinals.add(row.getEpisodeOrdinal());
    }
    return ordinals;
  }

  /**
   * 작품 제목 3축 — 로마자는 대응 열이 없어 버린다(ARCH §4.1).
   *
   * <p>파이프라인이 그 작품을 한 번도 수집하지 않았으면 세 축이 전부 비어 있다. 오류가 아니다 — 그때 적재할 회차도 0건이고, 시각만 찍힌 작품이 남는다.
   */
  private static AnimeTitles titlesOf(Optional<AnimeMetaView> animeRow) {
    return animeRow
        .map(
            row ->
                new AnimeTitles(
                    blankToNull(row.getTitleKo()),
                    blankToNull(row.getTitleEnglish()),
                    blankToNull(row.getTitleNative())))
        .orElseGet(() -> new AnimeTitles(null, null, null));
  }

  private static List<EpisodeTitles> episodesOf(List<EpisodeMetaRow> rows) {
    List<EpisodeTitles> episodes = new ArrayList<>(rows.size());
    for (EpisodeMetaRow row : rows) {
      episodes.add(
          new EpisodeTitles(
              row.getEpisodeOrdinal(),
              blankToNull(row.getEpisodeTitleKo()),
              blankToNull(row.getEpisodeTitleEn())));
    }
    return episodes;
  }

  /**
   * 공백만 든 값을 «미저작»으로 접는다.
   *
   * <p>서빙 축의 번역 표에 not-blank {@code CHECK}가 걸려 있어 공백 문자열은 적재 자체가 거부된다. 그리고 그 제약의 취지가 곧 이 접기의 이유다 —
   * 공백만 든 값은 «저작됨»과 «미저작» 사이의 제3 상태를 만들어 화면에 빈 줄을 남긴다.
   */
  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
