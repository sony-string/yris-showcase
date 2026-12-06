package com.yris.admin.publish.service;

import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.Episode;
import com.yris.admin.crossdb.core.entity.Season;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository.StoredCoordinateRow;
import com.yris.admin.crossdb.core.repository.SeasonRepository;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import com.yris.admin.publish.dto.interdomain.result.MetaPublishResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.SeasonAxisResolver.Coordinate;
import com.yris.admin.publish.service.SeasonAxisResolver.SeasonAxis;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메타 게시의 <strong>쓰기 절반</strong> — 작품 하나가 통째로 한 트랜잭션에 들어간다(D-6).
 *
 * <p>읽기(계약 표면)와 갈라 둔 이유가 둘이다. 하나는 규약이다 — 한 {@code @Transactional}에 두 논리 DB를 넣지 않는다({@code
 * cross-database.md} §4-4 규칙 1). 다른 하나는 프록시다: 같은 클래스 안에서 자기 메서드를 부르면 트랜잭션 프록시를 지나지 않아, 경계가
 * <strong>조용히 사라진 채</strong> 동작한다.
 *
 * <p><strong>작품 단위 원자성이 계약이다.</strong> 시각이 찍혔다 = 그 시점 수집분의 회차 모수가 전부 들어갔다. 회차 단위로 쪼개면 「1~700화만 들어간
 * 작품」이 정상 상태로 존재하는데 화면엔 시각뿐이라 «어디까지 갔나»를 보여 줄 수단이 없다. 대가는 4,000화 작품이 마지막에 실패하면 처음부터라는 것인데, 남는 것이 없어
 * 재실행이 안전하므로 보정 장치를 두지 않는다.
 *
 * <p><strong>쓰기 순서는 시즌 → 번역 → 회차다.</strong> 가리켜질 쪽이 먼저다 — 번역 행과 그것을 가리키는 포인터가 같은 트랜잭션에 있어야 아무도 안
 * 가리키는 번역 행이 남지 않는다({@code decisions.md} D-44).
 */
@Service
public class MetaPublishWriter {

  private final AnimeRepository animeRepository;
  private final SeasonRepository seasonRepository;
  private final EpisodeRepository episodeRepository;
  private final TranslationRepository translationRepository;

  public MetaPublishWriter(
      AnimeRepository animeRepository,
      SeasonRepository seasonRepository,
      EpisodeRepository episodeRepository,
      TranslationRepository translationRepository) {
    this.animeRepository = animeRepository;
    this.seasonRepository = seasonRepository;
    this.episodeRepository = episodeRepository;
    this.translationRepository = translationRepository;
  }

  /**
   * 대조 → 적재 → 시각 갱신을 한 트랜잭션으로 끝낸다.
   *
   * <p>대조를 이 경계 <strong>안</strong>에서 하는 것은 판정 재료와 쓰기가 같은 스냅샷을 봐야 하기 때문이다. 밖에서 읽으면 판정과 INSERT 사이에 다른
   * 실행이 회차를 세울 수 있고, 그때 «대조는 통과했는데 저장은 어긋난» 상태가 만들어진다.
   *
   * @param titles 작품 제목 3축 — <strong>비어 있는 열만</strong> 채운다(수기 교정 보존)
   * @param episodes 적재 대상 회차 전량 — 통산 회차 오름차순
   * @param axis 검사 5종을 통과한 시즌 구간
   * @param now 이번 실행의 시각
   * @throws PublishException 그 작품이 없으면 {@code anime-not-found}, 저장된 통산 번호가 어긋나면 {@code
   *     absolute-number-conflict}
   */
  @Transactional("coreTransactionManager")
  public MetaPublishResult load(
      long animeId,
      AnimeTitles titles,
      List<EpisodeTitles> episodes,
      SeasonAxis axis,
      Instant now) {
    Anime anime =
        animeRepository
            .findById(animeId)
            .orElseThrow(
                () -> PublishException.animeNotFound("anime %d does not exist".formatted(animeId)));

    List<StoredCoordinateRow> stored = episodeRepository.findStoredCoordinates(animeId);
    verifyStoredOrdinals(stored, axis);

    Map<Integer, Long> seasonIdByNumber = existingSeasonIds(animeId);
    Set<Integer> loadedOrdinals = new HashSet<>();
    for (StoredCoordinateRow row : stored) {
      loadedOrdinals.add(row.getAbsoluteNumber());
    }

    int addedSeasons = 0;
    int addedEpisodes = 0;
    int addedTranslations = 0;
    for (EpisodeTitles episode : episodes) {
      if (loadedOrdinals.contains(episode.ordinal())) {
        continue;
      }
      Coordinate coordinate = coordinateOf(axis, episode.ordinal());
      Long seasonId = seasonIdByNumber.get(coordinate.seasonNumber());
      if (seasonId == null) {
        seasonId = seasonRepository.save(Season.of(animeId, coordinate.seasonNumber())).getId();
        seasonIdByNumber.put(coordinate.seasonNumber(), seasonId);
        addedSeasons++;
      }
      Translation title =
          translationRepository.save(Translation.authored(episode.ko(), episode.en()));
      addedTranslations++;
      episodeRepository.save(
          Episode.of(
              seasonId, animeId, coordinate.episodeNumber(), episode.ordinal(), title.getId()));
      addedEpisodes++;
    }

    fillAnimeTitle(anime, titles);
    anime.markMetaPublished(now);
    return new MetaPublishResult(now, addedSeasons, addedEpisodes, addedTranslations);
  }

  /**
   * 저장된 회차의 좌표가 지금 수집분과 같은가 — 어긋나면 <strong>작품 통째로</strong> 거부한다(D-4).
   *
   * <p>서버가 스스로 고치지 않는다. 기존 행을 밀면 이미 나가 있는 게시본의 {@code N}과 갈려 사용자가 다른 회차를 본다 — 유일 제약이 {@code
   * DEFERRABLE}이라 «밀 수는 있다»는 것이 곧 «밀어도 된다»는 뜻은 아니다.
   *
   * <p>구간 밖으로 밀려난 회차도 같은 거절이다. 수집분이 줄어 옛 회차가 갈 곳을 잃은 상태이고, 그것 역시 이 스토리가 풀 수 있는 문제가 아니다.
   */
  private static void verifyStoredOrdinals(List<StoredCoordinateRow> stored, SeasonAxis axis) {
    for (StoredCoordinateRow row : stored) {
      Optional<Coordinate> current = axis.coordinateOf(row.getAbsoluteNumber());
      if (current.isEmpty()) {
        throw PublishException.absoluteNumberConflict(
            "stored episode %d falls outside every season span in the current collection"
                .formatted(row.getAbsoluteNumber()));
      }
      Coordinate coordinate = current.get();
      if (coordinate.seasonNumber() != row.getSeasonNumber()
          || coordinate.episodeNumber() != row.getEpisodeNumber()) {
        throw PublishException.absoluteNumberConflict(
            "stored episode %d sits at season %d episode %d but the current collection maps it to season %d episode %d"
                .formatted(
                    row.getAbsoluteNumber(),
                    row.getSeasonNumber(),
                    row.getEpisodeNumber(),
                    coordinate.seasonNumber(),
                    coordinate.episodeNumber()));
      }
    }
  }

  private Map<Integer, Long> existingSeasonIds(long animeId) {
    Map<Integer, Long> byNumber = new HashMap<>();
    for (Season season : seasonRepository.findByAnimeIdOrderBySeasonNumber(animeId)) {
      byNumber.put(season.getSeasonNumber(), season.getId());
    }
    return byNumber;
  }

  /**
   * 작품 제목의 <strong>비어 있는 언어 열만</strong> 채운다(FR-7 · SC-3).
   *
   * <p>값이 든 열은 건드리지 않는다 — 어드민이 고쳐 둔 제목을 다음 메타 게시가 옛 수집값으로 되돌리는 것이 정확히 이 규칙이 막는 사고다.
   *
   * <p>{@code anime.title_translation_id}가 {@code NOT NULL}이라 가리킬 행은 언제나 있다. 없다면 그것은 이 경로의 문제가 아니라
   * 작품 등록이 깨졌다는 뜻이므로, 조용히 새 행을 만들어 덮지 않는다.
   */
  private void fillAnimeTitle(Anime anime, AnimeTitles titles) {
    translationRepository
        .findById(anime.getTitleTranslationId())
        .ifPresent(title -> title.fillMissingTexts(titles.ko(), titles.en(), titles.jp()));
  }

  private static Coordinate coordinateOf(SeasonAxis axis, int ordinal) {
    return axis.coordinateOf(ordinal)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "episode ordinal %d passed the span check but has no coordinate"
                        .formatted(ordinal)));
  }

  /**
   * 작품 제목 3축 — 로마자는 실리지 않는다.
   *
   * <p>{@code translation}이 {@code ko}·{@code en}·{@code jp} 세 열이라 로마자에 대응하는 자리가 없다(ARCH-FDH-146
   * §4.1). 열을 늘리는 결정은 다국어 데이터 컨벤션(D-43)의 소유이고 이 슬라이스의 것이 아니다.
   *
   * @param ko {@code title_ko}. 미확보면 {@code null}
   * @param en {@code title_english}. 규칙은 같다
   * @param jp {@code title_native} — 원제가 이 자리에 실린다
   */
  public record AnimeTitles(String ko, String en, String jp) {}

  /**
   * 적재 대상 회차 하나 — 통산 회차와 제목 2언어.
   *
   * <p>제목이 둘 다 비어 있어도 번역 행을 세운다. 포인터를 비워 두면 나중에 제목을 채우는 경로가 «행을 만들고 포인터를 건다»는 두 단계가 되고, 그 둘이 다른
   * 트랜잭션에 갈리면 고아 번역 행이 남는다(D-44).
   *
   * @param ordinal 파이프라인의 통산 회차 — 그대로 {@code absolute_number}가 된다(D-4)
   * @param ko 회차 한국어 제목. 미확보면 {@code null}
   * @param en 회차 영어 제목. 규칙은 같다
   */
  public record EpisodeTitles(int ordinal, String ko, String en) {}
}
