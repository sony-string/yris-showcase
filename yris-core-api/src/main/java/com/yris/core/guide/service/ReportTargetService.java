package com.yris.core.guide.service;

import com.yris.core.guide.dto.interdomain.query.ReportTargetQuery;
import com.yris.core.guide.dto.interdomain.result.ReportTargetResult;
import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideCatalogRepository.AnimeMetaRow;
import com.yris.core.guide.repository.GuideCatalogRepository.EpisodeAxisRow;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 가이드 오류 신고가 가리키는 회차를 해석한다 — 작품 축의 읽기 경로를 문의 도메인에 빌려주는 자리다.
 *
 * <p>가이드 조회와 같은 판정을 쓴다: 공개는 작품과 회차 두 값이 모두 {@code opened}일 때뿐이다. 신고는 공개된 회차에만 성립하므로 닫힌 회차를 가리키는 신고는
 * 해석 실패로 돌려보낸다.
 *
 * <p><b>실패 사유를 나누지 않는다</b>: 작품이 없든, 닫혀 있든, 회차 번호가 축에 없든 호출부가 받는 것은 빈 값 하나다. 사유를 갈라 주면 공개하지 않은
 * 작품·회차의 존재가 신고 폼으로 확인된다. 실제 사유는 여기 로그에만 남는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportTargetService {

  /** 화이트리스트 판정 — {@code opened}만 공개이고 그 밖의 값은 전부 비공개다. */
  private static final String OPENED = "opened";

  private final GuideCatalogRepository catalogRepository;
  private final EpisodeAxisResolver episodeAxisResolver;

  /** 제목 해소 언어는 한국어로 고정한다 — 이 결과를 쓰는 곳이 어드민·Slack 이라 표시 언어가 한국어다. */
  private static final String LANG_KO = "ko";

  public Optional<ReportTargetResult> resolve(ReportTargetQuery query) {
    Optional<AnimeMetaRow> anime = catalogRepository.findAnime(query.animeId(), LANG_KO);
    if (anime.isEmpty() || !OPENED.equals(anime.get().publishStatus())) {
      log.info(
          "신고 회차 해석 실패 — 작품 부재 또는 비공개: animeId={}, season={}, episode={}",
          query.animeId(),
          query.seasonNumber(),
          query.episodeNumber());
      return Optional.empty();
    }

    Optional<EpisodeAxisRow> episode =
        episodeAxisResolver.resolve(
            query.animeId(), query.seasonNumber(), query.episodeNumber(), LANG_KO);
    if (episode.isEmpty() || !OPENED.equals(episode.get().episodeStatus())) {
      log.info(
          "신고 회차 해석 실패 — 회차 부재 또는 비공개: animeId={}, season={}, episode={}",
          query.animeId(),
          query.seasonNumber(),
          query.episodeNumber());
      return Optional.empty();
    }

    return Optional.of(new ReportTargetResult(episode.get().episodeId(), anime.get().title()));
  }
}
