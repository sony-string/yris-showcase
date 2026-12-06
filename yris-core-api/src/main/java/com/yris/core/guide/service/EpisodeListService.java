package com.yris.core.guide.service;

import com.yris.core.guide.dto.interdomain.query.EpisodeListQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeDisplayNumbersResult;
import com.yris.core.guide.dto.interdomain.result.EpisodeItemResult;
import com.yris.core.guide.dto.interdomain.result.EpisodeListResult;
import com.yris.core.guide.dto.interdomain.result.EpisodePointResult;
import com.yris.core.guide.dto.interdomain.result.SeasonEpisodesResult;
import com.yris.core.guide.exception.GuideNotFoundException;
import com.yris.core.guide.exception.GuideNotFoundReason;
import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideCatalogRepository.AnimeMetaRow;
import com.yris.core.guide.repository.GuideCatalogRepository.EpisodeListRow;
import com.yris.core.guide.repository.GuideViewRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 회차 선택 모달의 목록 조회 (SPEC-FDH-26-episode-dialog ED-d · SPEC-FDH-112-web §2.11).
 *
 * <p>404 마스킹은 작품 층까지만이다(부재·closed — 가이드 조회와 동일 계열). 회차의 {@code closed}는 404가 아니라 <b>목록에서 생략</b>한다 —
 * 두 축이 독립이라 작품 closed가 회차 값을 바꾸지 않고, 모달은 "선택 가능한 회차"만 보이면 된다.
 *
 * <p><b>게시 상한(publishedCeiling)을 함께 싣는다</b>(ARCH-FDH-112 §5 — ED-d의 「상한을 보지 않음」을 뒤집음). 회차 추론 패널이 후보
 * 버튼의 「준비 중」을 판정하는 데 쓴다(LD-9). 상한은 <b>목록을 막지 않는다</b>: 게시 이력이 없거나, 메타 조회가 실패하거나, 상한이 회차 축 밖이면 상한만
 * null이고 목록은 200이다. 모달의 폼은 상한과 무관하게 동작해야 하고, null은 화면에서 「준비 중」이라 덜 열리는 쪽으로만 어긋난다.
 *
 * <p>호출 형태는 {@link GuideService}와 같다: DynamoDB 메타 GetItem을 PG 조회보다 먼저 출발시킨다. PG 읽기는 JdbcTemplate 단건
 * 조회라 트랜잭션을 열지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EpisodeListService {

  private final GuideCatalogRepository catalogRepository;
  private final GuideViewRepository viewRepository;
  private final EpisodeAxisResolver episodeAxisResolver;
  private final MeterRegistry meterRegistry;

  public EpisodeListResult load(EpisodeListQuery query) {
    // 작품 메타(게시 상한)는 목록 조립과 무관하다 — PG보다 먼저 출발시킨다. 404 마스킹이 먼저 나면
    // 이 future의 결과는 아무도 읽지 않고 버려진다(§3.8).
    CompletableFuture<Optional<Integer>> ceilingFuture = startCeilingLookup(query.animeId());

    AnimeMetaRow anime =
        catalogRepository
            .findAnime(query.animeId(), query.lang())
            .orElseThrow(() -> masked(GuideNotFoundReason.ANIME_NOT_FOUND, query));
    if (closed(anime.publishStatus())) {
      throw masked(GuideNotFoundReason.ANIME_CLOSED, query);
    }

    List<SeasonEpisodesResult> seasons = new ArrayList<>();
    int currentSeason = -1;
    List<EpisodeItemResult> episodes = null;
    // 행은 시즌·회차 오름차순으로 온다(쿼리 계약) — 한 번 훑으며 시즌 경계에서 끊는다.
    for (EpisodeListRow row : catalogRepository.findEpisodeList(query.animeId(), query.lang())) {
      if (closed(row.episodeStatus())) {
        continue;
      }
      if (row.seasonNumber() != currentSeason) {
        currentSeason = row.seasonNumber();
        episodes = new ArrayList<>();
        seasons.add(new SeasonEpisodesResult(currentSeason, episodes));
      }
      episodes.add(
          new EpisodeItemResult(
              row.episodeNumber(),
              row.title(),
              row.absoluteNumber(),
              row.episodeId(),
              row.displayEpisodeNumber()));
    }
    return new EpisodeListResult(seasons, publishedCeiling(query, ceilingFuture));
  }

  /**
   * 그 작품의 표시 번호 표 — 가이드 페이지 첫 HTML이 회차 이름을 적을 때 쓴다(SPEC-FDH-371-api).
   *
   * <p>목록과 같은 조회({@code findEpisodeList})를 읽어 식이 SQL 한 곳에만 있게 한다. 404 마스킹·게시 상한은 보지 않는다 — 부르는 쪽이 이미
   * 가이드를 읽었고, 표는 표기에만 쓰인다. 가린 회차도 표에 담는다(그 회차 이름이 나올 일이 없어 해가 없다).
   */
  public EpisodeDisplayNumbersResult loadDisplayNumbers(long animeId, String lang) {
    Map<Integer, Map<Integer, Integer>> bySeason = new HashMap<>();
    for (EpisodeListRow row : catalogRepository.findEpisodeList(animeId, lang)) {
      bySeason
          .computeIfAbsent(row.seasonNumber(), season -> new HashMap<>())
          .put(row.episodeNumber(), row.displayEpisodeNumber());
    }
    return new EpisodeDisplayNumbersResult(bySeason);
  }

  /** SDK가 요청 조립 단계에서 동기로 던지는 경우도 같은 실패 경로(null)로 모은다. */
  private CompletableFuture<Optional<Integer>> startCeilingLookup(long animeId) {
    try {
      return viewRepository.findPublishedCeiling(animeId);
    } catch (RuntimeException lookupFailed) {
      return CompletableFuture.failedFuture(lookupFailed);
    }
  }

  /**
   * 게시 상한(통산 N)을 튜플로 바꾼다 — 경로는 {@code GuideService.ceilingTuple()}과 같다.
   *
   * <p>가이드 조회와 달리 실패를 던지지 않는다: 가이드는 상한이 없으면 열 수 없는 화면이지만, 목록은 상한 없이도 폼이 선다(§2.11 4).
   */
  private EpisodePointResult publishedCeiling(
      EpisodeListQuery query, CompletableFuture<Optional<Integer>> ceilingFuture) {
    Optional<Integer> ceiling;
    try {
      ceiling = ceilingFuture.join();
    } catch (RuntimeException lookupFailed) {
      // join은 CompletionException으로 감싸 던진다 — 원인(DynamoDB 예외)은 cause에 있다.
      log.warn(
          "회차 목록 게시 상한 조회 실패 — 상한을 null로 내보냅니다: animeId={}, lang={}",
          query.animeId(),
          query.lang(),
          lookupFailed);
      PublishedCeilingSignal.increment(
          meterRegistry, PublishedCeilingSignal.REASON_DYNAMODB, query.animeId());
      return null;
    }
    if (ceiling.isEmpty()) {
      // 메타 아이템 없음 = 게시 이력 없음. 정상 상태라 로그·지표를 남기지 않는다.
      return null;
    }
    return episodeAxisResolver
        .toTuple(query.animeId(), ceiling.get(), query.lang())
        .map(row -> new EpisodePointResult(row.seasonNumber(), row.episodeNumber()))
        .orElseGet(
            () -> {
              log.warn(
                  "회차 목록 게시 상한이 회차 축 밖입니다(게시본·축 불일치) — 상한을 null로 내보냅니다: animeId={}, ceiling={}",
                  query.animeId(),
                  ceiling.get());
              PublishedCeilingSignal.increment(
                  meterRegistry, PublishedCeilingSignal.REASON_AXIS, query.animeId());
              return null;
            });
  }

  private static boolean closed(String publishStatus) {
    // 화이트리스트 판정(D-15 6항) — opened만 노출.
    return !"opened".equals(publishStatus);
  }

  private GuideNotFoundException masked(GuideNotFoundReason reason, EpisodeListQuery query) {
    log.info(
        "회차 목록 404 마스킹: reason={}, animeId={}, lang={}", reason, query.animeId(), query.lang());
    return new GuideNotFoundException();
  }
}
