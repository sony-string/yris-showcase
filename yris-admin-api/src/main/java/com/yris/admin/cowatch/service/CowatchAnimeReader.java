package com.yris.admin.cowatch.service;

import com.yris.admin.anime.service.OnboardingContractGateway;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 우리 작품·회차 읽기 — core는 readOnly 경계, 등록 TMDB 식별자는 guide_gen 계약 뷰(§5.4, {@code cross-database.md} §4).
 *
 * <p>같이보기 조회는 core를 부르지 않는다(SD-24). 여기는 어드민이 연결 화면을 그리려고 core를 직접 읽는 자리다. core 연결이 실패하면 503이다(§2).
 * guide_gen 읽기는 표시용이라 실패를 삼키고 WARN과 null로 답한다(§3.3).
 */
@Service
public class CowatchAnimeReader {

  private static final Logger LOG = LoggerFactory.getLogger(CowatchAnimeReader.class);

  private final AnimeRepository animeRepository;
  private final EpisodeRepository episodeRepository;
  private final OnboardingContractGateway onboardingContractGateway;

  public CowatchAnimeReader(
      AnimeRepository animeRepository,
      EpisodeRepository episodeRepository,
      OnboardingContractGateway onboardingContractGateway) {
    this.animeRepository = animeRepository;
    this.episodeRepository = episodeRepository;
    this.onboardingContractGateway = onboardingContractGateway;
  }

  /** 우리 회차 한 줄. */
  public record OurEpisode(
      long episodeId, int absoluteNumber, int seasonNumber, int episodeNumber) {}

  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public boolean animeExists(long animeId) {
    return animeRepository.existsById(animeId);
  }

  /** 그 우리 작품의 회차 전부, 우리 통산 순. 메타 게시 전이면 비어 있다(SD-16). */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public List<OurEpisode> episodes(long animeId) {
    return episodeRepository.findCowatchLinkRows(animeId).stream()
        .map(
            row ->
                new OurEpisode(
                    row.getEpisodeId(),
                    row.getAbsoluteNumber(),
                    row.getSeasonNumber(),
                    row.getEpisodeNumber()))
        .toList();
  }

  /** 철회하지 않은 등록의 TMDB 식별자. 없거나 guide_gen 읽기가 실패하면 null(실패는 WARN, 케이스 102). */
  public Long registrationTmdbId(long animeId) {
    try {
      return onboardingContractGateway.findActiveRegistrationTmdbId(animeId).orElse(null);
    } catch (RuntimeException exception) {
      LOG.warn(
          "등록 TMDB 식별자를 읽지 못했다 — null로 답한다. animeId={} cause={}",
          animeId,
          exception.getClass().getSimpleName());
      return null;
    }
  }
}
