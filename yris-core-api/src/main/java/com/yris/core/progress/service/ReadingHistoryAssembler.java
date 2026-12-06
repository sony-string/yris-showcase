package com.yris.core.progress.service;

import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.AxisPoint;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.EpisodePoint;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.Item;
import com.yris.core.progress.entity.GuideProgress;
import com.yris.core.progress.entity.GuideRecentView;
import com.yris.core.progress.repository.AnimeCatalogRepository;
import com.yris.core.progress.repository.AnimeCatalogRepository.AnimeTitle;
import com.yris.core.progress.repository.AnimeCatalogRepository.EpisodeKey;
import com.yris.core.progress.repository.GuideProgressRepository;
import com.yris.core.progress.repository.GuideRecentViewRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 축별 파생 현재 값 + 제목을 이어보기 응답 모양으로 조립·정렬한다 — 순수 함수 (FR-15 · §6 D-8).
 *
 * <p><b>SQL 정렬이 아니라 메모리 조립인 이유</b>: 두 축은 테이블도 쓰기 경로도 갈라져 있어(D-40) 한 문장으로 조인하면 축 독립이 쿼리 안에서 흐려진다.
 * 축별로 따로 읽어 여기서 합치면 정렬·폴백 규칙이 조합표로 곧장 검증된다(케이스 33). 규모도 전량 반환이 성립하는 수준이다(§6 D-8).
 */
final class ReadingHistoryAssembler {

  private ReadingHistoryAssembler() {}

  /**
   * 정렬 = 2그룹 (§6 D-8 · D-40).
   *
   * <p>① 최근 조회가 있는 작품이 앞, 그룹 안에서 최근 조회 시각 내림차순 ② 최근 조회 없이 선언만 한 작품이 뒤, 그룹 안에서 선언 시각 내림차순.
   *
   * <p>두 축 시각을 한 저울에 올리는 단일 {@code COALESCE} 정렬을 쓰지 않는 이유는, 방금 선언만 한 작품이 실제로 보던 작품을 밀어내 "이어보기 = 보던
   * 것"이라는 의미가 흐려지기 때문이다(§6 D-8 기각 대안).
   *
   * <p>3차 키로 {@code animeId}를 둔 것은 시각 동률에서도 순서가 흔들리지 않게 하기 위해서다 — 정렬이 결정적이어야 소비 화면·테스트가 재현된다.
   */
  private static final Comparator<Item> ORDER =
      Comparator.comparing((Item item) -> item.recentView() == null)
          .thenComparing(ReadingHistoryAssembler::sortTime, Comparator.reverseOrder())
          .thenComparingLong(Item::animeId);

  /**
   * 작품별 축 값 두 벌을 응답 항목으로 합친다 — DB에 닿지 않는 조립 규칙 전부가 여기 있다.
   *
   * @param progressByAnime 작품별 파생 현재 진행도(작품별 최신 이벤트에서 나온 값)
   * @param recentViewByAnime 작품별 파생 현재 최근 조회
   */
  static ReadingHistoryResult assemble(
      Map<Long, AxisPoint> progressByAnime,
      Map<Long, AxisPoint> recentViewByAnime,
      Map<Long, AnimeTitle> titles) {
    // 두 축 중 하나라도 있는 작품이 항목이 된다 — 선언만 한 작품도 빠지지 않는다(D-40).
    TreeSet<Long> animeIds = new TreeSet<>(progressByAnime.keySet());
    animeIds.addAll(recentViewByAnime.keySet());

    List<Item> items =
        animeIds.stream()
            .map(animeId -> item(animeId, progressByAnime, recentViewByAnime, titles))
            .sorted(ORDER)
            .toList();
    return new ReadingHistoryResult(items);
  }

  private static Item item(
      Long animeId,
      Map<Long, AxisPoint> progressByAnime,
      Map<Long, AxisPoint> recentViewByAnime,
      Map<Long, AnimeTitle> titles) {
    AxisPoint progress = progressByAnime.get(animeId);
    AxisPoint recentView = recentViewByAnime.get(animeId);
    AnimeTitle title = titles.get(animeId);
    if (title == null) {
      // 두 축 모두 episode에 물리 FK를 건다(V4) — 여기가 비면 스키마 불변식이 깨진 것이라 조용히 넘기지 않는다.
      throw new IllegalStateException("작품 축에 없는 작품이 읽음 이력에 있습니다: animeId=%d".formatted(animeId));
    }

    // 착지 = 최근 조회, 없으면 진행도 폴백(D-40) — 항목이 존재하는 한 둘 중 하나는 반드시 있다.
    AxisPoint landingSource = recentView != null ? recentView : progress;
    return new Item(
        animeId,
        title.ko(),
        title.en(),
        new EpisodePoint(landingSource.season(), landingSource.episode()),
        progress,
        recentView);
  }

  /** 그룹 안의 정렬 키 — 1그룹은 최근 조회 시각, 2그룹은 선언 시각이다. */
  private static Instant sortTime(Item item) {
    return item.recentView() != null ? item.recentView().updatedAt() : item.progress().updatedAt();
  }

  /**
   * 사용자의 두 축 <b>파생 현재 값</b>을 읽어 조립까지 끝낸다 — 조회 경로와 병합 경로의 <b>공용 진입</b>이다.
   *
   * <p>여기 둔 이유: 병합 응답은 "통합 조회와 같은 모양"이어야 하는데(§5), 두 경로가 각자 조립하면 그 약속이 코드 두 곳에 흩어져 어긋날 자리가 생긴다.
   * 리포지토리를 인자로 받는 것은 이 클래스를 빈으로 만들지 않기 위해서다 — 상태가 없고 트랜잭션도 호출자(서비스)가 소유한다.
   *
   * <p>축마다 조회 2회다: ① 작품별 최신 이벤트 id(윈도우 함수) ② 그 id들의 엔티티. 저장된 {@code episode_id}를 (시즌, 회차)로 펴는 조회는 두
   * 축이 함께 쓴다(§4 — 저장은 id 단일, 와이어는 튜플).
   */
  static ReadingHistoryResult load(
      Long userId,
      GuideProgressRepository guideProgressRepository,
      GuideRecentViewRepository guideRecentViewRepository,
      AnimeCatalogRepository animeCatalogRepository) {
    List<GuideProgress> progressEvents =
        guideProgressRepository.findAllById(
            guideProgressRepository.findLatestEventIdPerAnime(userId));
    List<GuideRecentView> recentViewEvents =
        guideRecentViewRepository.findAllById(
            guideRecentViewRepository.findLatestEventIdPerAnime(userId));

    Set<Long> episodeIds = new LinkedHashSet<>();
    progressEvents.forEach(event -> episodeIds.add(event.getEpisodeId()));
    recentViewEvents.forEach(event -> episodeIds.add(event.getEpisodeId()));
    Map<Long, EpisodeKey> positions = animeCatalogRepository.findEpisodePositions(episodeIds);

    Map<Long, AxisPoint> progressByAnime =
        pointsByAnime(
            progressEvents.stream()
                .map(event -> new AxisEvent(event.getEpisodeId(), event.getCreatedAt()))
                .toList(),
            positions);
    Map<Long, AxisPoint> recentViewByAnime =
        pointsByAnime(
            recentViewEvents.stream()
                .map(event -> new AxisEvent(event.getEpisodeId(), event.getCreatedAt()))
                .toList(),
            positions);

    Set<Long> animeIds = new LinkedHashSet<>(progressByAnime.keySet());
    animeIds.addAll(recentViewByAnime.keySet());
    return assemble(
        progressByAnime, recentViewByAnime, animeCatalogRepository.findTitles(animeIds));
  }

  /** 이벤트(회차 id + 시각)를 작품별 축 값으로 편다 — 파생 조회가 작품별 1건만 주므로 덮어쓸 일이 없다. */
  private static Map<Long, AxisPoint> pointsByAnime(
      List<AxisEvent> events, Map<Long, EpisodeKey> positions) {
    Map<Long, AxisPoint> byAnime = new LinkedHashMap<>();
    for (AxisEvent event : events) {
      EpisodeKey position = positions.get(event.episodeId());
      if (position == null) {
        // episode에 물리 FK가 걸려 있어(V4) 해석이 비는 것은 스키마 불변식이 깨진 경우뿐이다.
        throw new IllegalStateException(
            "작품 축에 없는 회차가 읽음 이력에 있습니다: episodeId=%d".formatted(event.episodeId()));
      }
      byAnime.put(
          position.animeId(),
          new AxisPoint(position.season(), position.episode(), event.createdAt()));
    }
    return byAnime;
  }

  /** 축 무관 이벤트 표현 — 두 엔티티가 같은 모양이라 조립 로직을 한 벌로 유지한다. */
  private record AxisEvent(long episodeId, Instant createdAt) {}
}
