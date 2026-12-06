package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.query.ExternalAnimeCandidateQuery;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Conflict;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.ProviderBlock;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.ExternalIdConflictFinder.Snapshot;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 두 공급자를 동시에 부르고, <strong>한쪽의 실패를 그 블록에 가둔다</strong>.
 *
 * <p>격리가 이 서비스의 존재 이유다(PRD NFR-1). 외부 공급자는 우리가 못 고치는 의존이라 «가끔 죽는다»가 정상 조건이고, 그때 요청 전체를 실패시키면 살아 있는
 * 쪽 후보까지 못 쓰게 된다. 두 공급자가 모두 죽어도 {@code 200}인 것도 같은 이유다 — 폼에는 식별자를 손으로 넣는 경로가 늘 열려 있다.
 *
 * <p><strong>캐시하지 않는다</strong>(ARCH §6 D-4). 2차 규모에서 실익이 없고 무효화 규칙만 는다 — 어드민이 «다시 검색»을 눌렀는데 옛 결과가
 * 나오면 그것을 설명할 방법이 없다.
 */
@Service
public class ExternalAnimeCandidateService {

  private static final Logger LOG = LoggerFactory.getLogger(ExternalAnimeCandidateService.class);

  /** 검색어 상한. 이보다 긴 값은 사람이 친 검색어가 아니라 실수로 붙여넣은 본문이다. */
  private static final int MAX_SEARCH_TERM_LENGTH = 100;

  private final AnilistCandidateProvider anilistCandidateProvider;
  private final TmdbCandidateProvider tmdbCandidateProvider;
  private final ExternalIdConflictFinder externalIdConflictFinder;
  private final ExecutorService externalProviderExecutor;

  public ExternalAnimeCandidateService(
      AnilistCandidateProvider anilistCandidateProvider,
      TmdbCandidateProvider tmdbCandidateProvider,
      ExternalIdConflictFinder externalIdConflictFinder,
      ExecutorService externalProviderExecutor) {
    this.anilistCandidateProvider = anilistCandidateProvider;
    this.tmdbCandidateProvider = tmdbCandidateProvider;
    this.externalIdConflictFinder = externalIdConflictFinder;
    this.externalProviderExecutor = externalProviderExecutor;
  }

  /**
   * 검색어로 두 공급자의 후보를 모아 겹침을 붙여 돌려준다.
   *
   * <p>검증이 <strong>공급자 호출 앞</strong>에 있는 것은 의도다. 빈 검색어로 외부 서비스를 두 번 부르는 것은 우리 레이트리밋을 남의 사정에 태우는
   * 일이고, 그 왕복은 결과가 정해져 있다.
   */
  public ExternalAnimeCandidatesResult search(ExternalAnimeCandidateQuery query) {
    String searchTerm = requireSearchTerm(query.searchTerm());

    CompletableFuture<List<Candidate>> anilist =
        callProvider(() -> anilistCandidateProvider.search(searchTerm));
    CompletableFuture<List<Candidate>> tmdb =
        callProvider(() -> tmdbCandidateProvider.search(searchTerm));

    // 겹침 판정은 실패를 삼키지 않는다 — «겹침 없음»으로 잘못 그리는 것보다 요청을 실패시키는 편이 낫다.
    Snapshot snapshot = externalIdConflictFinder.snapshot(null);

    return new ExternalAnimeCandidatesResult(
        block(
            anilist, candidate -> snapshot.animeUsingAnilistMediaId((int) candidate.providerId())),
        block(tmdb, candidate -> snapshot.animeUsingTmdbSeriesId(candidate.providerId())));
  }

  private CompletableFuture<List<Candidate>> callProvider(Supplier<List<Candidate>> call) {
    return CompletableFuture.supplyAsync(call, externalProviderExecutor);
  }

  /**
   * 공급자 하나의 결과를 블록으로 접는다 — <strong>실패가 여기서 멈춘다</strong>.
   *
   * <p>어떤 실패든 같은 블록 상태가 된다: 연결 거부·타임아웃·오류 응답·레이트리밋({@code 429})·GraphQL 오류 모두 «지금 이 공급자로는 못 찾는다»라는
   * 한 가지 사실이고, 화면이 그 사실에 대해 할 수 있는 일도 하나다(다시 시도하거나 손으로 입력).
   */
  private static ProviderBlock block(
      CompletableFuture<List<Candidate>> candidates,
      Function<Candidate, java.util.Optional<Long>> owner) {
    try {
      return ProviderBlock.ok(
          candidates.join().stream()
              .map(
                  candidate ->
                      owner
                          .apply(candidate)
                          .map(animeId -> candidate.withConflict(new Conflict(animeId)))
                          .orElse(candidate))
              .toList());
    } catch (RuntimeException exception) {
      LOG.warn("외부 공급자 조회가 실패했다 — 그 블록만 failed로 내린다", exception);
      return ProviderBlock.failed();
    }
  }

  private static String requireSearchTerm(String searchTerm) {
    if (searchTerm == null || searchTerm.isBlank()) {
      throw AnimeException.missingRequiredField("query");
    }
    String trimmed = searchTerm.trim();
    if (trimmed.length() > MAX_SEARCH_TERM_LENGTH) {
      throw AnimeException.missingRequiredField("query");
    }
    return trimmed;
  }
}
