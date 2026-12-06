package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.command.UploadCoverCommand;
import com.yris.admin.anime.dto.interdomain.result.CoverUploadResult;
import com.yris.admin.anime.dto.interdomain.result.TmdbPostersResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.common.guidepage.GuidePageCache;
import com.yris.admin.common.image.CoverImageValidator;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.common.image.ImageStoreException;
import com.yris.admin.common.image.TmdbImages;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 커버 업로드 — 검증 → 저장소 업로드 → 키 기록.
 *
 * <p><strong>순서를 뒤집을 수 없다.</strong> 키를 저장소가 반환하므로(키가 콘텐츠 주소다 — {@code FDH-9} SD-64) 업로드 전에는 적을 키가
 * 없다. 그래서 «업로드는 됐는데 키가 안 박힌» 잔해가 생길 수 있고, 콘텐츠 주소라 그 잔해가 저절로 덮이지도 않는다 — 고아로 남기고 지우지 않는다(SPEC §8: 작품
 * 15개·어드민 3명 규모에서 청소 잡을 두고 유지하는 비용이 더 크다).
 *
 * <p><strong>업로드는 트랜잭션 밖이다.</strong> 외부 호출을 트랜잭션 안에 넣으면 저장소가 느린 만큼 DB 커넥션을 쥔 채 기다린다. 키 UPDATE만
 * {@link AnimeRecordWriter}의 core 경계에 든다.
 *
 * <p>키를 기록하면 그 작품의 가이드 페이지 캐시를 지운다 — 커버가 가이드 페이지의 공유 미리보기 이미지라서다.
 *
 * <p>업로드가 실패하면 키를 갱신하지 않는다 — <strong>이전 커버가 그대로 살아 있다</strong>. 커버가 등록 설정 저장과 다른 엔드포인트라 다른 설정 저장은
 * 애초에 이 실패에 걸리지 않는다(PRD NFR-2).
 *
 * <p>커버 원본으로 고를 <strong>TMDB 포스터 목록</strong>도 여기서 낸다(SD-4). 서버는 주소만 만들고 이미지를 받지 않는다 — 화면이 원본을 받아
 * 2:3으로 잘라 위의 업로드로 올린다(ARCH §6 D-5).
 */
@Service
public class AnimeCoverService {

  /** 작품당 커버 1장이라 식별자 자리가 고정이다 — {@code cover/<animeId>/cover}. */
  private static final String KEY_STEM_FORMAT = "cover/%d/cover";

  private final AnimeRecordWriter animeRecordWriter;
  private final ImageStore imageStore;
  private final OnboardingContractGateway onboardingContractGateway;
  private final TmdbCandidateProvider tmdbCandidateProvider;
  private final String assetBaseUrl;
  private final GuidePageCache guidePageCache;

  public AnimeCoverService(
      AnimeRecordWriter animeRecordWriter,
      ImageStore imageStore,
      OnboardingContractGateway onboardingContractGateway,
      TmdbCandidateProvider tmdbCandidateProvider,
      @Value("${yris.asset.base-url}") String assetBaseUrl,
      GuidePageCache guidePageCache) {
    this.animeRecordWriter = animeRecordWriter;
    this.imageStore = imageStore;
    this.onboardingContractGateway = onboardingContractGateway;
    this.tmdbCandidateProvider = tmdbCandidateProvider;
    this.assetBaseUrl = assetBaseUrl;
    this.guidePageCache = guidePageCache;
  }

  public CoverUploadResult upload(UploadCoverCommand command) {
    long animeId = command.animeId();
    String contentType = CoverImageValidator.requireSupportedImage(command.bytes());
    if (!animeRecordWriter.exists(animeId)) {
      throw AnimeException.animeNotFound(animeId);
    }

    String key;
    try {
      key = imageStore.put(KEY_STEM_FORMAT.formatted(animeId), command.bytes(), contentType);
    } catch (ImageStoreException exception) {
      throw AnimeException.coverUploadFailed(exception.getMessage());
    }

    animeRecordWriter.attachCover(animeId, key);
    // 커버는 가이드 페이지 첫 HTML의 공유 미리보기 이미지다.
    guidePageCache.invalidate(animeId);
    return new CoverUploadResult(animeId, absoluteUrl(key));
  }

  /**
   * TMDB 포스터 목록 — 철회되지 않은 등록 설정의 TMDB 시리즈 식별자로 한 번 부른다. 쓰기가 없다.
   *
   * <p>등록 설정이 없거나 철회됐으면 TMDB를 부르지 않고 빈 목록이다 — 화면은 그것으로 «고를 포스터가 없다»를 그린다. TMDB 실패는 404를 포함해 전부
   * {@code 502 tmdb-unavailable}이다.
   */
  public TmdbPostersResult tmdbPosters(long animeId) {
    Optional<Long> tmdbSeriesId = onboardingContractGateway.findActiveRegistrationTmdbId(animeId);
    if (tmdbSeriesId.isEmpty()) {
      return new TmdbPostersResult(List.of());
    }

    TmdbCandidateProvider.Posters fetched;
    try {
      fetched = tmdbCandidateProvider.fetchPosters(tmdbSeriesId.get());
    } catch (RuntimeException exception) {
      throw AnimeException.tmdbUnavailable(
          "TMDB tv/%d posters: %s".formatted(tmdbSeriesId.get(), exception.getMessage()));
    }

    return new TmdbPostersResult(
        orderPosters(fetched).stream()
            .map(
                image ->
                    new TmdbPostersResult.Poster(
                        image.filePath(),
                        image.width(),
                        image.height(),
                        TmdbImages.url("original", image.filePath()),
                        TmdbImages.url("w342", image.filePath())))
            .toList());
  }

  /**
   * 언어 표기({@code iso_639_1})가 없는 포스터만 TMDB 순서로 두고, 대표 포스터와 같은 {@code file_path}를 첫 자리로 옮긴다(SD-4).
   *
   * <p>언어 없는 포스터만 두는 것은 커버가 en·ko 사용자에게 같은 한 장으로 나가기 때문이다. 같이보기 배경 목록과 같은 규칙이다(FDH-230 LD-12).
   */
  static List<TmdbCandidateProvider.PosterImage> orderPosters(
      TmdbCandidateProvider.Posters fetched) {
    List<TmdbCandidateProvider.PosterImage> neutral =
        new ArrayList<>(
            fetched.images().stream().filter(image -> image.language() == null).toList());
    if (fetched.posterPath() != null) {
      for (int index = 0; index < neutral.size(); index++) {
        if (fetched.posterPath().equals(neutral.get(index).filePath())) {
          neutral.addFirst(neutral.remove(index));
          break;
        }
      }
    }
    return neutral;
  }

  /**
   * 저장된 키에 설정된 base를 붙여 완성 URL을 만든다.
   *
   * <p>base가 설정값인 것은 CDN 도메인이 바뀌어도 저장된 행을 손대지 않기 위해서다 — 그것이 키를 저장하는 이유이기도 하다(ARCH §6 D-5).
   */
  private String absoluteUrl(String key) {
    String base =
        assetBaseUrl.endsWith("/")
            ? assetBaseUrl.substring(0, assetBaseUrl.length() - 1)
            : assetBaseUrl;
    return base + "/" + key;
  }
}
