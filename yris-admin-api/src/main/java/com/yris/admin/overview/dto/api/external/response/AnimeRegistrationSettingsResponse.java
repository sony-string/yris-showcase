package com.yris.admin.overview.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 등록 설정 카드 — 등록 표면을 그대로 내린다.
 *
 * <p><strong>등록 폼과 같은 어휘를 쓴다.</strong> 이 응답이 편집 프리필의 재료라, 계약 쪽 표기로 내리면 화면이 저장 직전에 다시 번역해야 한다. 계약
 * 표기와 API 표기 사이의 옮김은 서버 한 곳에서만 일어난다.
 *
 * <p>블록 선택과 삽입곡 원천도 함께 싣는다. 카드가 그것을 그리지 않더라도 편집 화면이 프리필로 쓰는 값이고, 없는 값을 채우려고 화면이 등록 표면을 따로 한 번 더 부르는
 * 왕복이 생기지 않게 한다.
 *
 * @param wikiEntrypoint 위키 진입점 호스트. 비어 있으면 필수 재료 결손이라 생성 잡이 거부한다
 * @param sourceToggles 수집 채널 스위치. 등록에 실린 적이 없으면 {@code null}
 * @param anilistMediaIds 시즌별 외부 작품 식별자. 미등록이면 {@code null}
 * @param tmdbSeriesId 한국어 회차 제목 수집용 시리즈 식별자
 * @param blockSelection 생성할 블록 선택 집합. 빈 목록도 필수 재료 결손이다
 * @param musicSource 삽입곡 목록의 원천 선언
 * @param withdrawnAt 철회 시각. 비어 있으면 등록이 유효하다
 * @param withdrawnBy 철회한 어드민 이름
 * @param useSubtitle 얇은 회차는 자막으로 줄거리 만들기(자막 보충) 여부
 * @param subtitleBasis 자막으로 줄거리를 만들 회차 지정. 지정이 없으면 빈 목록과 비어 있는 시작점이다
 */
public record AnimeRegistrationSettingsResponse(
    String wikiEntrypoint,
    SourceToggles sourceToggles,
    List<AnilistMediaId> anilistMediaIds,
    Long tmdbSeriesId,
    List<String> blockSelection,
    String musicSource,
    Instant withdrawnAt,
    String withdrawnBy,
    boolean useSubtitle,
    SubtitleBasis subtitleBasis) {

  /**
   * 시즌별 외부 작품 식별자 — 시즌마다 식별자가 갈리는 장기 시리즈를 잇는 값이라 하나가 아니라 목록이다.
   *
   * @param season 시즌 번호
   * @param mediaId 그 시즌의 외부 작품 식별자
   */
  public record AnilistMediaId(Integer season, Integer mediaId) {}

  /**
   * 수집 채널 스위치 — 「끌 수 있는 것」만 어휘에 있다.
   *
   * @param subs 자막 수집 여부. {@code null}이면 등록에 실린 적이 없다는 뜻이고 그것은 어댑터 기본값(끔)이다
   * @param anilistImage 인물 이미지 수집 여부. 같은 규칙이다
   */
  public record SourceToggles(Boolean subs, Boolean anilistImage) {}

  /**
   * 자막으로 줄거리를 만들 회차 지정 — 등록 요청 본문과 같은 모양이다(편집 화면이 그대로 되돌려 보낸다).
   *
   * @param ordinals 자막으로 지정한 통산 회차(오름차순)
   * @param fromOrdinal 「N화 이후」 시작점. 비어 있으면 없다
   */
  public record SubtitleBasis(List<Integer> ordinals, Integer fromOrdinal) {}
}
