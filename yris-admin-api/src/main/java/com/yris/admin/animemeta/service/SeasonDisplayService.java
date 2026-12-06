package com.yris.admin.animemeta.service;

import com.yris.admin.animemeta.dto.interdomain.command.UpdateSeasonDisplayStartCommand;
import com.yris.admin.animemeta.dto.interdomain.result.SeasonDisplayListResult;
import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.Season;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.SeasonRepository;
import com.yris.admin.crossdb.core.repository.SeasonRepository.SeasonDisplayRow;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * 시즌 표시 번호 — 「회차」 탭 맨 위 영역의 조회와 시작 번호 저장(SPEC-FDH-371-api · PRD-FDH-371 FR-1).
 *
 * <p>서빙 DB {@code season} 칸 하나를 바로 쓴다(ARCH-FDH-371 D-1). 파이프라인 계약·게시를 거치지 않으므로 저장 즉시 사용자 회차 목록에
 * 반영된다.
 *
 * <p>표시 번호는 이 클래스가 계산하지 않는다 — {@link SeasonRepository#findDisplayRows}의 SQL이 계산한 값을 묶기만 한다(D-2).
 *
 * <p>저장하면 커밋 뒤 그 작품의 가이드 페이지 캐시를 지운다 — 가이드 첫 HTML의 제목·이전/다음 링크가 회차 이름을 표시 번호로 적어서, 지우지 않으면 옛 번호가 한
 * 시간 남는다.
 *
 * <p>동시성 제어 장치를 두지 않는다. 값 하나짜리 칸이라 최악이 «마지막 쓰기 승»이다.
 */
@Service
public class SeasonDisplayService {

  /** 시작 번호 상한 — 표시 번호 식의 정수 넘침을 막는다(core-api V36 CHECK 와 같은 값). */
  static final int MAX_DISPLAY_START_NUMBER = 9999;

  private final AnimeRepository animeRepository;
  private final SeasonRepository seasonRepository;
  private final GuidePageCache guidePageCache;

  public SeasonDisplayService(
      AnimeRepository animeRepository,
      SeasonRepository seasonRepository,
      GuidePageCache guidePageCache) {
    this.animeRepository = animeRepository;
    this.seasonRepository = seasonRepository;
    this.guidePageCache = guidePageCache;
  }

  /**
   * 적재된 시즌 전량 — 시즌·회차 오름차순.
   *
   * @throws AnimeMetaException 작품이 없으면 {@code anime-not-found}
   */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public SeasonDisplayListResult list(long animeId) {
    requireAnime(animeId);
    return new SeasonDisplayListResult(group(seasonRepository.findDisplayRows(animeId, null)));
  }

  /**
   * 시작 번호 저장 — 그 시즌 칸 하나만 바꾸고 바뀐 시즌 한 줄을 돌려준다. 같은 값으로 다시 불러도 결과가 같다.
   *
   * <p>다시 읽는 조회가 같은 트랜잭션의 JPQL이라, 그 앞에서 Hibernate가 바뀐 시즌을 먼저 내보낸다 — 돌려주는 표시 번호가 새 값 기준이다.
   *
   * @throws AnimeMetaException 값이 0 이상 정수가 아니면 {@code invalid-request}, 작품이 없으면 {@code
   *     anime-not-found}, 그 시즌이 없으면 {@code season-not-found}
   */
  @Transactional("coreTransactionManager")
  public SeasonDisplayListResult.Season updateDisplayStart(
      UpdateSeasonDisplayStartCommand command) {
    int displayStartNumber = displayStartNumber(command.displayStartNumber());
    requireAnime(command.animeId());
    Season season =
        seasonRepository
            .findByAnimeIdAndSeasonNumber(command.animeId(), command.seasonNumber())
            .orElseThrow(
                () ->
                    AnimeMetaException.seasonNotFound(
                        "season %d does not exist in anime %d"
                            .formatted(command.seasonNumber(), command.animeId())));
    season.changeDisplayStartNumber(displayStartNumber);
    guidePageCache.invalidate(command.animeId());
    return group(seasonRepository.findDisplayRows(command.animeId(), command.seasonNumber()))
        .getFirst();
  }

  /**
   * 0~9999 정수만 받는다(PRD SD-3 · 상한은 core DB CHECK 와 같다). 소수·문자열·{@code null}·키 누락·int 범위 밖은 모두 같은
   * 거절이다.
   */
  static int displayStartNumber(JsonNode node) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToInt()
        || node.intValue() < 0
        || node.intValue() > MAX_DISPLAY_START_NUMBER) {
      throw AnimeMetaException.invalidRequest(
          "displayStartNumber must be an integer in 0..%d but was %s"
              .formatted(MAX_DISPLAY_START_NUMBER, node));
    }
    return node.intValue();
  }

  /** 시즌 × 회차 행을 시즌 한 줄씩으로 묶는다 — 행 순서(시즌·회차 오름차순)를 그대로 둔다. */
  private static List<SeasonDisplayListResult.Season> group(List<SeasonDisplayRow> rows) {
    Map<Integer, SeasonDisplayListResult.Season> bySeason = new LinkedHashMap<>();
    for (SeasonDisplayRow row : rows) {
      SeasonDisplayListResult.Season season =
          bySeason.computeIfAbsent(
              row.getSeasonNumber(),
              number ->
                  new SeasonDisplayListResult.Season(
                      number, row.getDisplayStartNumber(), new ArrayList<>()));
      // 회차가 없는 시즌은 회차 칸이 빈 한 줄로 온다(LEFT JOIN).
      if (row.getAbsoluteNumber() != null) {
        season
            .episodes()
            .add(
                new SeasonDisplayListResult.Episode(
                    row.getAbsoluteNumber(),
                    row.getEpisodeNumber(),
                    row.getDisplayEpisodeNumber()));
      }
    }
    return List.copyOf(bySeason.values());
  }

  private void requireAnime(long animeId) {
    if (!animeRepository.existsById(animeId)) {
      throw AnimeMetaException.animeNotFound("anime %d does not exist".formatted(animeId));
    }
  }
}
