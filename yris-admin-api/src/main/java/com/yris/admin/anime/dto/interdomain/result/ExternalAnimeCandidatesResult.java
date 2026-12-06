package com.yris.admin.anime.dto.interdomain.result;

import java.util.List;

/**
 * 외부 서비스 식별자 후보 — <strong>공급자별 독립 블록</strong>.
 *
 * <p>블록을 나누는 것이 이 응답의 요점이다. 한 공급자가 죽어도 다른 쪽 후보는 그대로 내려가야 하므로(PRD NFR-1), 실패는 요청 전체의 상태가 아니라
 * <strong>그 블록의 상태</strong>다. 두 공급자가 모두 죽어도 이 결과는 성립한다 — 식별자를 손으로 넣어 저장하는 경로가 폼에 늘 열려 있다.
 *
 * <p>두 축을 합치지 않는다 — AniList는 시즌별 목록이고 TMDB는 작품 단위 단일이라 같은 작품이 두 열에 다 나오는 것이 정상이다(스토리 결정 SD-9).
 */
public record ExternalAnimeCandidatesResult(ProviderBlock anilist, ProviderBlock tmdb) {

  /**
   * 공급자 하나의 결과.
   *
   * <p><strong>«후보 0건»과 «조회 실패»는 다른 상태다</strong>(PRD US-2.3). 0건은 {@code ok} + 빈 목록이고, 그때 화면은 «검색어를
   * 바꿔 보라»고 안내한다 — 실패로 접으면 «서버가 죽었나»로 읽혀 사람이 엉뚱한 데를 본다.
   */
  public record ProviderBlock(ProviderStatus status, List<Candidate> candidates) {

    public static ProviderBlock ok(List<Candidate> candidates) {
      return new ProviderBlock(ProviderStatus.ok, candidates);
    }

    public static ProviderBlock failed() {
      return new ProviderBlock(ProviderStatus.failed, List.of());
    }
  }

  /** 슬러그 그대로 나가는 값이라 상수도 소문자다. */
  public enum ProviderStatus {
    ok,
    failed
  }

  /**
   * 후보 하나.
   *
   * <p>{@code title}은 <strong>비교용 표시</strong>일 뿐 저장 대상이 아니다 — 제목의 원천은 파이프라인이 수집한 작품 메타 하나다(PRD
   * NFR-4).
   *
   * <p>{@code year}·{@code format}·{@code episodeCount}는 <strong>비면 빈 채로</strong> 내려간다. {@code 0}이나
   * 빈 문자열로 바꾸면 «0화»와 «회차 수를 모른다»가 같은 값이 되고, 표기 판단이 서버로 새어 들어온다. 방영 중 작품은 회차 수가, 미방영작은 매체 종류가 실제로 비어
   * 온다(2026-08-17 AniList 실호출로 확인).
   */
  public record Candidate(
      long providerId,
      String title,
      Integer year,
      String format,
      Integer episodeCount,
      boolean isLiveAction,
      Conflict conflict) {

    public Candidate withConflict(Conflict attached) {
      return new Candidate(providerId, title, year, format, episodeCount, isLiveAction, attached);
    }
  }

  /**
   * 이 식별자를 이미 쓰고 있는 작품.
   *
   * <p>작품 식별자만 싣는다 — 어드민은 제목을 저장하지 않으므로 더 실을 것이 없다(PRD NFR-4).
   */
  public record Conflict(long animeId) {}
}
