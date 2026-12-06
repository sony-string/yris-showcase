package com.yris.core.trending.service;

import com.yris.core.anime.dto.interdomain.query.PublishedAnimeCardsQuery;
import com.yris.core.anime.dto.interdomain.result.AnimeCardResult;
import com.yris.core.anime.service.AnimeListService;
import com.yris.core.trending.dto.interdomain.query.TrendingQuery;
import com.yris.core.trending.dto.interdomain.result.TrendingResult;
import com.yris.core.trending.repository.TrendingSnapshotRepository;
import com.yris.core.trending.repository.TrendingSnapshotRepository.SnapshotRow;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 순위 조회 — 저장된 가장 최근 스냅숏을 읽기만 한다(NFR-2). 요청마다 다시 계산하지 않는다.
 *
 * <p>순위 변화는 약 24시간 전 스냅숏과 비교한다: {@code 지금 칸 - 24h} 이전의 가장 최근 칸이 비교 대상이고, 그 칸이 {@code 지금 칸 - 25h}보다
 * 오래됐으면(계산이 오래 멈췄거나 배포 직후) 비교 대상이 없다.
 *
 * <p>제목·커버는 작품 목록 카드와 같은 방식으로 채운다({@link AnimeListService#findPublishedCards}). 스냅숏 뒤에 목록에서 내려간 작품은
 * 그 줄을 빼고 낸다 — 다음 계산부터는 순위에서도 빠진다.
 */
@Service
@RequiredArgsConstructor
public class TrendingService {

  private static final Duration COMPARE_AGO = Duration.ofHours(24);
  private static final Duration COMPARE_LIMIT = Duration.ofHours(25);

  private final TrendingSnapshotRepository trendingSnapshotRepository;
  private final AnimeListService animeListService;

  public TrendingResult load(TrendingQuery query) {
    Optional<Instant> latest = trendingSnapshotRepository.findLatestTakenAt();
    if (latest.isEmpty()) {
      return new TrendingResult(null, List.of());
    }
    Instant takenAt = latest.get();
    Map<Long, SnapshotRow> previous =
        trendingSnapshotRepository
            .findLatestTakenAtNotAfter(takenAt.minus(COMPARE_AGO))
            .filter(compareAt -> !compareAt.isBefore(takenAt.minus(COMPARE_LIMIT)))
            .map(
                compareAt ->
                    trendingSnapshotRepository.findRows(compareAt).stream()
                        .collect(Collectors.toMap(SnapshotRow::animeId, Function.identity())))
            .orElse(null);
    Map<Long, AnimeCardResult> cards =
        animeListService.findPublishedCards(new PublishedAnimeCardsQuery(query.lang())).stream()
            .collect(Collectors.toMap(AnimeCardResult::animeId, Function.identity()));

    List<TrendingResult.Item> items =
        trendingSnapshotRepository.findRows(takenAt).stream()
            .map(row -> toItem(row, cards.get(row.animeId()), previous))
            .filter(Objects::nonNull)
            .toList();
    return new TrendingResult(takenAt, items);
  }

  private static TrendingResult.Item toItem(
      SnapshotRow row, AnimeCardResult card, Map<Long, SnapshotRow> previous) {
    if (card == null) {
      return null;
    }
    String kind = null;
    Integer delta = null;
    if (!row.filler() && previous != null) {
      SnapshotRow before = previous.get(row.animeId());
      if (before == null || before.filler()) {
        kind = "NEW";
      } else if (before.rank() > row.rank()) {
        kind = "UP";
        delta = before.rank() - row.rank();
      } else if (before.rank() < row.rank()) {
        kind = "DOWN";
        delta = row.rank() - before.rank();
      } else {
        kind = "SAME";
      }
    }
    return new TrendingResult.Item(
        row.rank(), row.animeId(), card.title(), card.coverAssetUrl(), kind, delta);
  }
}
