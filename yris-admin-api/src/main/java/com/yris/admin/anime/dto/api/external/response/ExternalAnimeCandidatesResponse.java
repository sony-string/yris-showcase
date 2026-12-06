package com.yris.admin.anime.dto.api.external.response;

import java.util.List;

/**
 * 후보 조회 응답 — 공급자별 독립 블록.
 *
 * <p>service 반환 타입을 그대로 내리지 않고 여기서 한 번 옮긴다. 웹 경계와 도메인 경계를 같은 타입으로 쓰면 필드 이름 하나가 두 계약을 동시에 바꾸고, 구조 룰이
 * 그 결합을 막는다({@code backend-module.md} 룰 1).
 *
 * <p>{@code year}·{@code format}·{@code episodeCount}는 <strong>비면 비운 채로</strong> 나간다 — 표기는 화면이 정한다.
 */
public record ExternalAnimeCandidatesResponse(ProviderBlock anilist, ProviderBlock tmdb) {

  /** {@code status}는 {@code "ok"} 아니면 {@code "failed"} 둘뿐이다. 후보 0건은 {@code "ok"} + 빈 목록이다. */
  public record ProviderBlock(String status, List<Candidate> candidates) {}

  public record Candidate(
      long providerId,
      String title,
      Integer year,
      String format,
      Integer episodeCount,
      boolean isLiveAction,
      Conflict conflict) {}

  /** 이 식별자를 이미 쓰는 작품. 겹치지 않으면 필드 자체가 {@code null}이다. */
  public record Conflict(long animeId) {}
}
