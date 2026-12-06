package com.yris.admin.publish.service;

import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.crossdb.core.entity.Anime;
import com.yris.admin.crossdb.core.entity.AnimeListBadge;
import com.yris.admin.crossdb.core.entity.AnimePublishStatus;
import com.yris.admin.crossdb.core.entity.Episode;
import com.yris.admin.crossdb.core.entity.Translation;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.core.repository.EpisodeRepository;
import com.yris.admin.crossdb.core.repository.TranslationRepository;
import com.yris.admin.publish.dto.interdomain.command.UpdateAnimeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateEpisodeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateListBadgeCommand;
import com.yris.admin.publish.dto.interdomain.result.ListBadgeResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityToggleResult;
import com.yris.admin.publish.exception.PublishException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공개 축 — 작품과 회차를 각각 여닫는다(FR-13·14·17).
 *
 * <p><strong>두 축은 서로 전파하지 않는다</strong>(SD-6 · SC-6). 한 축의 UPDATE가 다른 축을 건드리지 않아야 «다시 열면 숨기기 전의 회차별
 * 값이 그대로 돌아온다»가 성립한다(US-4.3) — 전파하면 닫을 때 회차 값이 덮여 사라지고, 그 사실은 다시 열어 본 뒤에야 드러난다. 실효 노출은 두 값의 AND라
 * 상위를 닫으면 어차피 안 보인다.
 *
 * <p><strong>게시본을 건드리지 않는다</strong>(US-4.2). 노출 축과 게시본은 다른 축이고, 숨긴 동안에도 게시본은 저장소에 그대로 남는다 — 다시 열면
 * 곧바로 이전 상태로 돌아오는 것이 그 성질의 귀결이다. 「사라질 게시본 건수」는 <strong>영향 범위 안내</strong>이지 삭제 예고가 아니다.
 *
 * <p>동시성 제어 장치를 두지 않는다(D-9). 최악이 «마지막 쓰기 승»이고 두 축이 독립이라 손상이 없다.
 *
 * <p>공개 축을 바꾸면 커밋 뒤 그 작품의 가이드 페이지 캐시를 지운다. 닫은 작품·회차의 가이드 본문이 사용자 웹 첫 HTML에 한 시간 남지 않게 하고, 연 회차가 곧바로
 * 보이게 한다. 목록 강조는 가이드 페이지에 실리지 않아 지우지 않는다.
 *
 * <p>작품 목록 강조도 여기서 바꾼다. 화면의 같은 패널에서 작품 공개 바로 아래에 있고, 공개 축과 마찬가지로 작품 행의 한 칸만 바꾸는 토글이라서다. 두 칸은 서로
 * 건드리지 않는다.
 */
@Service
public class VisibilityService {

  private final AnimeRepository animeRepository;
  private final EpisodeRepository episodeRepository;
  private final TranslationRepository translationRepository;
  private final PublishContractGateway contractGateway;
  private final GuidePageCache guidePageCache;

  public VisibilityService(
      AnimeRepository animeRepository,
      EpisodeRepository episodeRepository,
      TranslationRepository translationRepository,
      PublishContractGateway contractGateway,
      GuidePageCache guidePageCache) {
    this.animeRepository = animeRepository;
    this.episodeRepository = episodeRepository;
    this.translationRepository = translationRepository;
    this.contractGateway = contractGateway;
    this.guidePageCache = guidePageCache;
  }

  /**
   * 공개 축 한 벌 — 작품 상태와 「숨기면 사라질 게시본」 건수.
   *
   * <p>건수의 모수가 <strong>작품 전체</strong>다. 지금 보고 있는 경계로 좁히면 그 수치가 실제 영향 범위보다 작아 보인다(ARCH §4.1 ·
   * US-4.1).
   *
   * @throws PublishException 작품이 없으면 {@code anime-not-found}
   */
  @Transactional(transactionManager = "coreTransactionManager", readOnly = true)
  public VisibilityResult read(long animeId) {
    Anime anime = requireAnime(animeId);
    return new VisibilityResult(
        anime.getPublishStatus().name(),
        contractGateway.countPublishedViews(animeId),
        codeOf(anime.getListBadge()));
  }

  /**
   * 목록 강조 변경 — {@code anime.list_badge} <strong>하나만</strong> 바꾼다. {@code null}이면 강조를 끈다.
   *
   * <p>공개 상태를 보지 않는다. 닫힌 작품에도 미리 켜 둘 수 있고, 강조를 바꿔도 노출 축은 그대로다. 가이드가 준비 중인 작품에서 강조를 무시하는 것은 읽는
   * 쪽(core-api 작품 목록)의 일이라 여기서 막지 않는다.
   *
   * <p>멱등이다. 같은 값으로 다시 불러도 결과가 같으므로 화면이 재요청을 막을 필요가 없다.
   *
   * @throws PublishException 키가 없거나 어휘 밖 값이면 {@code invalid-request}, 작품이 없으면 {@code
   *     anime-not-found}
   */
  @Transactional("coreTransactionManager")
  public ListBadgeResult updateListBadge(UpdateListBadgeCommand command) {
    AnimeListBadge listBadge = PublishRequestValidator.listBadge(command.listBadge());
    Anime anime = requireAnime(command.animeId());
    anime.changeListBadge(listBadge);
    return new ListBadgeResult(codeOf(listBadge));
  }

  private static String codeOf(AnimeListBadge listBadge) {
    return listBadge == null ? null : listBadge.code();
  }

  /**
   * 작품 공개 토글 — {@code anime.publish_status} <strong>하나만</strong> 바꾼다.
   *
   * <p>멱등이다. 같은 값으로 다시 불러도 결과가 같으므로 화면이 재요청을 막을 필요가 없다.
   *
   * @throws PublishException 어휘 밖 값이면 {@code invalid-request}, 작품이 없으면 {@code anime-not-found}
   */
  @Transactional("coreTransactionManager")
  public VisibilityToggleResult updateAnime(UpdateAnimeVisibilityCommand command) {
    AnimePublishStatus status = PublishRequestValidator.status(command.status());
    Anime anime = requireAnime(command.animeId());
    if (status == AnimePublishStatus.opened) {
      requireTitles(anime);
    }
    anime.changeVisibility(status);
    guidePageCache.invalidate(command.animeId());
    return new VisibilityToggleResult(status.name());
  }

  /**
   * 공개 전 한국어·영어 작품 제목 확인(FR-19 · SD-14).
   *
   * <p>사용자 사이트 작품 목록은 공개 작품 하나라도 요청 언어 제목이 비면 목록 전체를 실패시킨다(core-api {@code AnimeListService}). 그래서
   * 여는 쪽에서 막는다. 빈 값의 기준도 사이트와 같게 {@code NULL}·공백뿐을 함께 본다. 일본어는 서빙 언어가 아니라 보지 않는다.
   *
   * <p>현재 상태와 무관하게 {@code opened} 요청이면 본다 — 이미 열린 작품에 다시 보내도 제목이 비면 거절이다. 닫기는 보지 않는다: 제목 빈 채 열린 작품을
   * 내리는 탈출구라서다.
   */
  private void requireTitles(Anime anime) {
    Translation title =
        anime.getTitleTranslationId() == null
            ? null
            : translationRepository.findById(anime.getTitleTranslationId()).orElse(null);
    List<String> missing = new ArrayList<>();
    if (title == null || blank(title.getKoText())) {
      missing.add("ko");
    }
    if (title == null || blank(title.getEnText())) {
      missing.add("en");
    }
    if (!missing.isEmpty()) {
      throw PublishException.animeTitleMissing(
          "anime %d cannot be opened: title missing for %s".formatted(anime.getId(), missing),
          missing);
    }
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }

  /**
   * 회차 공개 토글 — 그 회차의 {@code publish_status} <strong>하나만</strong> 바꾼다.
   *
   * <p>회차를 작품과 함께 짚는다. 식별자만으로 찾으면 남의 작품의 회차를 그 작품의 것인 양 바꾸게 되고, 소속이 어긋나는 것과 아예 없는 것은 같은 거절이다 — 응답이
   * «남의 작품의 회차 번호»를 실존 신호로 나르지 않게 하려는 것이다.
   *
   * @throws PublishException 어휘 밖 값이면 {@code invalid-request}, 그 작품에 그 회차가 없으면 {@code
   *     episode-not-found}
   */
  @Transactional("coreTransactionManager")
  public VisibilityToggleResult updateEpisode(UpdateEpisodeVisibilityCommand command) {
    AnimePublishStatus status = PublishRequestValidator.status(command.status());
    Episode episode =
        episodeRepository
            .findByIdAndAnimeId(command.episodeId(), command.animeId())
            .orElseThrow(
                () ->
                    PublishException.episodeNotFound(
                        "episode %d does not belong to anime %d"
                            .formatted(command.episodeId(), command.animeId())));
    episode.changeVisibility(status);
    guidePageCache.invalidate(command.animeId());
    return new VisibilityToggleResult(status.name());
  }

  private Anime requireAnime(long animeId) {
    return animeRepository
        .findById(animeId)
        .orElseThrow(
            () -> PublishException.animeNotFound("anime %d does not exist".formatted(animeId)));
  }
}
