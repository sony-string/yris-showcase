package com.yris.admin.anime.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.admin.anime.dto.interdomain.query.ExternalAnimeCandidateQuery;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.Candidate;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult.ProviderStatus;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.ExternalIdConflictFinder.Snapshot;
import com.yris.admin.common.exception.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * 두 공급자를 <strong>동시에</strong> 부르고 실패를 블록에 가둔다.
 *
 * <p>여기서 보는 것은 후보의 내용이 아니라 <strong>실패와 시간이 어떻게 번지는가</strong>다 — 공급자 응답 해석은 각 provider 테스트가 본다.
 */
class ExternalAnimeCandidateServiceTest {

  private static final Candidate ANILIST_CANDIDATE =
      new Candidate(21, "ONE PIECE", 1999, "TV", null, false, null);
  private static final Candidate TMDB_CANDIDATE =
      new Candidate(37_854, "원피스", 1999, "TV", null, false, null);

  private AnilistCandidateProvider anilist;
  private TmdbCandidateProvider tmdb;
  private ExternalIdConflictFinder conflictFinder;
  private ExecutorService executor;
  private ExternalAnimeCandidateService service;

  @BeforeEach
  void setUp() {
    anilist = Mockito.mock(AnilistCandidateProvider.class);
    tmdb = Mockito.mock(TmdbCandidateProvider.class);
    conflictFinder = Mockito.mock(ExternalIdConflictFinder.class);
    executor = Executors.newVirtualThreadPerTaskExecutor();
    service = new ExternalAnimeCandidateService(anilist, tmdb, conflictFinder, executor);

    given(conflictFinder.snapshot(any())).willReturn(new Snapshot(Map.of(), Map.of()));
  }

  @AfterEach
  void shutdownExecutor() {
    executor.close();
  }

  @Test
  @DisplayName("두 공급자가 응답하면 두 블록 다 ok")
  void returnsBothBlocks() {
    given(anilist.search(anyString())).willReturn(List.of(ANILIST_CANDIDATE));
    given(tmdb.search(anyString())).willReturn(List.of(TMDB_CANDIDATE));

    ExternalAnimeCandidatesResult result = search("One Piece");

    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.tmdb().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.anilist().candidates()).hasSize(1);
    assertThat(result.tmdb().candidates()).hasSize(1);
  }

  /**
   * 격리가 이 서비스의 존재 이유다 — 외부 공급자는 우리가 못 고치는 의존이라 «가끔 죽는다»가 정상 조건이다.
   *
   * <p>요청 전체를 실패시키면 살아 있는 쪽 후보까지 못 쓰게 된다.
   */
  @Test
  @DisplayName("한쪽이 죽어도 다른 쪽 후보는 그대로 나간다")
  void isolatesProviderFailure() {
    given(anilist.search(anyString())).willReturn(List.of(ANILIST_CANDIDATE));
    given(tmdb.search(anyString())).willThrow(new IllegalStateException("timeout"));

    ExternalAnimeCandidatesResult result = search("One Piece");

    assertThat(result.tmdb().status()).isEqualTo(ProviderStatus.failed);
    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.anilist().candidates()).containsExactly(ANILIST_CANDIDATE);
  }

  /** 둘 다 죽어도 성공 응답이다 — 폼에는 식별자를 손으로 넣는 경로가 늘 열려 있다(PRD NFR-1). */
  @Test
  @DisplayName("양쪽이 다 죽어도 결과 자체는 성립한다")
  void survivesTotalProviderOutage() {
    given(anilist.search(anyString())).willThrow(new IllegalStateException("down"));
    given(tmdb.search(anyString())).willThrow(new IllegalStateException("down"));

    ExternalAnimeCandidatesResult result = search("One Piece");

    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.failed);
    assertThat(result.tmdb().status()).isEqualTo(ProviderStatus.failed);
  }

  /** «조회 실패»와 «후보 0건»은 다른 상태다(PRD US-2.3) — 0건을 실패로 접으면 «서버가 죽었나»로 읽힌다. */
  @Test
  @DisplayName("후보 0건은 실패가 아니라 ok + 빈 목록이다")
  void treatsEmptyResultAsSuccess() {
    given(anilist.search(anyString())).willReturn(List.of());
    given(tmdb.search(anyString())).willReturn(List.of());

    ExternalAnimeCandidatesResult result = search("존재하지 않는 작품");

    assertThat(result.anilist().status()).isEqualTo(ProviderStatus.ok);
    assertThat(result.anilist().candidates()).isEmpty();
  }

  /**
   * 두 호출이 <strong>겹쳐서</strong> 돈다.
   *
   * <p>합산이면 3초를 넘겨 ARCH §2의 «후보 조회 p95 3초»를 깬다. 순차 실행은 기능적으로는 멀쩡해 보여 리뷰에서 지나가기 쉬운 결함이라 시간으로 잡는다.
   */
  @Test
  @DisplayName("두 공급자를 동시에 부른다 — 합산이 아니라 겹친다")
  void callsProvidersConcurrently() {
    given(anilist.search(anyString())).willAnswer(sleeping(Duration.ofMillis(600)));
    given(tmdb.search(anyString())).willAnswer(sleeping(Duration.ofMillis(600)));

    long startedAt = System.nanoTime();
    search("One Piece");
    Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

    assertThat(elapsed).isLessThan(Duration.ofMillis(1_000));
  }

  /** 캐시를 두지 않는다(ARCH §6 D-4) — «다시 검색»을 눌렀는데 옛 결과가 나오면 설명할 방법이 없다. */
  @Test
  @DisplayName("같은 검색어를 두 번 부르면 공급자도 두 번 불린다")
  void doesNotCache() {
    given(anilist.search(anyString())).willReturn(List.of(ANILIST_CANDIDATE));
    given(tmdb.search(anyString())).willReturn(List.of(TMDB_CANDIDATE));

    search("One Piece");
    search("One Piece");

    then(anilist).should(times(2)).search("One Piece");
    then(tmdb).should(times(2)).search("One Piece");
  }

  @Test
  @DisplayName("겹치는 식별자에만 그 작품이 붙고 나머지는 비어 있다")
  void attachesConflictToOverlappingCandidatesOnly() {
    given(anilist.search(anyString()))
        .willReturn(
            List.of(ANILIST_CANDIDATE, new Candidate(999, "다른 작품", null, null, null, false, null)));
    given(tmdb.search(anyString())).willReturn(List.of(TMDB_CANDIDATE));
    given(conflictFinder.snapshot(any()))
        .willReturn(new Snapshot(Map.of(21, 7L), Map.of(37_854L, 7L)));

    ExternalAnimeCandidatesResult result = search("One Piece");

    assertThat(result.anilist().candidates().getFirst().conflict().animeId()).isEqualTo(7L);
    assertThat(result.anilist().candidates().get(1).conflict()).isNull();
    assertThat(result.tmdb().candidates().getFirst().conflict().animeId()).isEqualTo(7L);
  }

  /**
   * 겹침 판정 실패는 삼키지 않는다.
   *
   * <p>«겹침 없음»으로 잘못 그리면 어드민이 같은 작품을 두 번 올리고, 그 오등록은 저장까지 간 뒤에야 드러난다(SPEC §8).
   */
  @Test
  @DisplayName("겹침 판정이 실패하면 요청 전체가 실패한다")
  void doesNotSwallowConflictLookupFailure() {
    given(anilist.search(anyString())).willReturn(List.of(ANILIST_CANDIDATE));
    given(tmdb.search(anyString())).willReturn(List.of(TMDB_CANDIDATE));
    given(conflictFinder.snapshot(any())).willThrow(new IllegalStateException("뷰 조회 실패"));

    assertThatThrownBy(() -> search("One Piece")).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("빈 검색어는 400이고 공급자를 부르지 않는다")
  void rejectsBlankSearchTermWithoutCallingProviders() {
    assertThatThrownBy(() -> search("   "))
        .isInstanceOfSatisfying(
            AnimeException.class,
            exception ->
                assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.MISSING_REQUIRED_FIELD))
        .hasMessage("query");

    then(anilist).should(never()).search(anyString());
    then(tmdb).should(never()).search(anyString());
  }

  /** 상한을 넘긴 값은 사람이 친 검색어가 아니라 실수로 붙여넣은 본문이다 — 그것으로 남의 서비스를 두 번 부르지 않는다. */
  @Test
  @DisplayName("100자를 넘는 검색어도 400이고 공급자를 부르지 않는다")
  void rejectsOverlongSearchTerm() {
    assertThatThrownBy(() -> search("가".repeat(101))).isInstanceOf(AnimeException.class);

    then(anilist).should(never()).search(anyString());
  }

  private ExternalAnimeCandidatesResult search(String searchTerm) {
    return service.search(new ExternalAnimeCandidateQuery(searchTerm));
  }

  private static org.mockito.stubbing.Answer<List<Candidate>> sleeping(Duration duration) {
    return invocation -> {
      Thread.sleep(duration);
      return List.of();
    };
  }
}
