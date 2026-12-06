package com.yris.admin.anime.dto.api.external.request;

import java.util.List;

/**
 * 작품 등록·설정 갱신 요청. {@code POST /v1/anime}와 {@code PUT /v1/anime/{animeId}/registration}이 <strong>같은
 * 본문</strong>을 받는다 — 등록 계약이 전체 덮어쓰기라 등록과 재등록이 같은 표면이다.
 *
 * <p><strong>검증 애노테이션을 붙이지 않는다.</strong> {@code @Valid}가 만든 실패는 Spring의 4xx 경로로 나가고, {@code
 * GlobalExceptionHandler}가 그 {@code type}을 {@code invalid-request}로 일괄로 덮는다 — 계약이 정한 {@code
 * missing-required-field}·{@code invalid-anilist-media-ids}가 응답에 나오지 않는다. 그래서 선검증은 service가 지고, 여기
 * 필드는 전부 <strong>없을 수 있는 값</strong>으로 받는다.
 *
 * <p><strong>작품 제목은 어느 필드로도 받지 않는다</strong> — 제목의 원천은 파이프라인이 수집한 작품 메타 하나다(PRD NFR-4). 어드민 폼의 제목 칸은
 * 외부 식별자 후보를 찾는 질의어일 뿐이라 이 경계를 넘어오지 않는다.
 *
 * <p><strong>등록자 이름도 받지 않는다</strong> — 세션에서 꺼낸다(PRD NFR-3). 본문으로 받으면 누구든 남의 이름으로 감사를 남길 수 있다.
 */
public record AnimeRegistrationRequest(
    String wikiEntrypoint,
    List<AnilistMediaId> anilistMediaIds,
    Long tmdbSeriesId,
    List<String> blockSelection,
    String musicSource,
    SourceToggles sourceToggles,
    Boolean useSubtitle,
    SubtitleBasis subtitleBasis) {

  /** 시즌별 AniList 미디어 식별자. 한 작품이 시즌마다 다른 미디어로 갈리므로 값 하나가 아니라 목록이다. */
  public record AnilistMediaId(Integer season, Integer mediaId) {}

  /** 소스별 사용 여부. 키 어휘 검사는 계약에 맡긴다(SPEC §3.2). */
  public record SourceToggles(Boolean subs, Boolean anilistImage) {}

  /**
   * 자막으로 줄거리를 만들 회차 지정 — 회차 목록과 「N화 이후」 시작점(통산 회차).
   *
   * <p>{@code useSubtitle}과 함께 <strong>생략하면 저장값 유지</strong>다. 두 필드는 등록 계약에 뒤늦게 붙어, 이 칸을 모르는 호출이
   * 재등록할 때 사람이 고른 회차를 지우지 않게 계약이 그렇게 정했다.
   */
  public record SubtitleBasis(List<Integer> ordinals, Integer fromOrdinal) {}
}
