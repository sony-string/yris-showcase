package com.yris.admin.anime.dto.interdomain.command;

import java.util.List;

/**
 * 등록·갱신의 service 입력. 두 경로가 같은 값을 나르므로 커맨드도 하나다.
 *
 * <p><strong>작품 식별자를 담지 않는다.</strong> 등록에서는 아직 없고(core INSERT가 발급한다), 갱신에서는 경로 변수라 본문 값이 아니다 — 커맨드에
 * 넣으면 «본문의 식별자와 경로의 식별자가 다르면?» 이라는 없어도 될 분기가 생긴다.
 *
 * <p>필드가 전부 <strong>없을 수 있는 값</strong>인 것은 의도다. 선검증은 service의 일이고(SPEC §6 — {@code @Valid}에 맡기면 계약이
 * 정한 슬러그가 응답에 나오지 않는다), 커맨드는 그 검증 <em>이전</em>의 입력을 그대로 나른다.
 */
public record AnimeRegistrationCommand(
    String wikiEntrypoint,
    List<AnilistMediaId> anilistMediaIds,
    Long tmdbSeriesId,
    List<String> blockSelection,
    String musicSource,
    SourceToggles sourceToggles,
    Boolean useSubtitle,
    SubtitleBasis subtitleBasis,
    String actorName) {

  /** 시즌별 AniList 미디어 식별자. */
  public record AnilistMediaId(Integer season, Integer mediaId) {}

  /** 소스별 사용 여부. 키 어휘 검사는 계약에 맡긴다(SPEC §3.2). */
  public record SourceToggles(Boolean subs, Boolean anilistImage) {}

  /** 자막으로 줄거리를 만들 회차 목록과 「N화 이후」 시작점. {@code null}이면 저장값 유지다. */
  public record SubtitleBasis(List<Integer> ordinals, Integer fromOrdinal) {}
}
