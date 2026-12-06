package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.query.ExternalAnimeTitleQuery;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeTitlesResult;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeTitlesResult.TitleBlock;
import com.yris.admin.anime.exception.AnimeException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 고른 식별자로 작품 제목을 불러온다 — AniList는 영어 제목, TMDB는 한국어 이름.
 *
 * <p>후보 조회({@link ExternalAnimeCandidateService})와 같은 방식이다: 두 공급자를 <strong>동시에</strong> 부르고 한쪽의 실패를
 * 그 블록에 가둔다. 캐시·재시도하지 않는다 — 어드민이 «다시 불러오기»를 눌렀는데 옛 값이 나오면 설명할 방법이 없다.
 *
 * <p>여기서 불러온 값은 화면이 곧바로 적용해 저장한다(스토리 결정 SD-16). 그래서 값 규칙을 파이프라인 수집과 같게 둔다 — 사람이 손대지 않은 제목이 나중 잡의
 * 수집값과 갈리지 않게.
 */
@Service
public class ExternalAnimeTitleService {

  private static final Logger LOG = LoggerFactory.getLogger(ExternalAnimeTitleService.class);

  private final AnilistCandidateProvider anilistCandidateProvider;
  private final TmdbCandidateProvider tmdbCandidateProvider;
  private final ExecutorService externalProviderExecutor;

  public ExternalAnimeTitleService(
      AnilistCandidateProvider anilistCandidateProvider,
      TmdbCandidateProvider tmdbCandidateProvider,
      ExecutorService externalProviderExecutor) {
    this.anilistCandidateProvider = anilistCandidateProvider;
    this.tmdbCandidateProvider = tmdbCandidateProvider;
    this.externalProviderExecutor = externalProviderExecutor;
  }

  /**
   * 받은 식별자마다 공급자를 부른다. 안 보낸 식별자의 블록은 {@code null}이고 그 공급자는 부르지 않는다.
   *
   * <p>검증이 <strong>공급자 호출 앞</strong>에 있다 — 형식이 틀린 식별자로 외부 서비스를 부르는 왕복은 결과가 정해져 있다.
   *
   * @throws AnimeException 둘 다 없으면 {@code missing-required-field}, 양의 정수가 아니면 {@code
   *     invalid-request}
   */
  public ExternalAnimeTitlesResult fetch(ExternalAnimeTitleQuery query) {
    boolean hasAnilist = present(query.anilistMediaId());
    boolean hasTmdb = present(query.tmdbSeriesId());
    if (!hasAnilist && !hasTmdb) {
      throw AnimeException.missingRequiredField("anilistMediaId,tmdbSeriesId");
    }
    Integer anilistMediaId =
        hasAnilist ? (int) requirePositive(query.anilistMediaId(), "anilistMediaId", true) : null;
    Long tmdbSeriesId =
        hasTmdb ? requirePositive(query.tmdbSeriesId(), "tmdbSeriesId", false) : null;

    CompletableFuture<String> anilist =
        anilistMediaId == null
            ? null
            : call(() -> anilistCandidateProvider.fetchEnglishTitle(anilistMediaId));
    CompletableFuture<String> tmdb =
        tmdbSeriesId == null
            ? null
            : call(() -> tmdbCandidateProvider.fetchKoreanTitle(tmdbSeriesId));

    return new ExternalAnimeTitlesResult(block(anilist), block(tmdb));
  }

  private CompletableFuture<String> call(Supplier<String> provider) {
    return CompletableFuture.supplyAsync(provider, externalProviderExecutor);
  }

  /** 공급자 하나의 결과를 블록으로 접는다 — 어떤 실패든 같은 {@code failed}다(후보 조회와 같은 이유). */
  private static TitleBlock block(CompletableFuture<String> title) {
    if (title == null) {
      return null;
    }
    try {
      return TitleBlock.ok(title.join());
    } catch (RuntimeException exception) {
      LOG.warn("외부 공급자 제목 조회가 실패했다 — 그 블록만 failed로 내린다", exception);
      return TitleBlock.failed();
    }
  }

  private static boolean present(String value) {
    return value != null && !value.isBlank();
  }

  /**
   * 양의 정수만 받는다. AniList 식별자는 GraphQL {@code Int}라 32비트 범위를 넘으면 형식 위반이다.
   *
   * @throws AnimeException 형식 위반이면 {@code invalid-request}({@code detail}은 항목 이름)
   */
  private static long requirePositive(String raw, String field, boolean intRange) {
    long value;
    try {
      value = Long.parseLong(raw.strip());
    } catch (NumberFormatException exception) {
      throw AnimeException.invalidRequest(field);
    }
    if (value < 1 || (intRange && value > Integer.MAX_VALUE)) {
      throw AnimeException.invalidRequest(field);
    }
    return value;
  }
}
