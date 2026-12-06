package com.yris.admin.overview.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 등록 설정 카드가 그리는 값 전부 — 등록 표면을 그대로 내린다.
 *
 * <p><strong>등록 폼과 같은 어휘를 쓴다.</strong> 이 응답이 편집 프리필의 재료라, 여기서 이름을 계약 쪽 표기로 내리면 화면이 저장 직전에 다시 번역해야
 * 한다. 계약 표기와 API 표기 사이의 옮김은 그 경계 한 곳에서만 일어난다.
 *
 * <p>철회는 행 삭제가 아니라 스탬프라, 철회된 작품도 설정 값을 그대로 들고 있다 — 화면은 그 스탬프로 철회 배지를 그리고 값은 계속 보여 준다.
 *
 * @param wikiEntrypoint 위키 진입점 호스트. 비어 있으면 필수 재료 결손이라 생성 잡이 거부한다
 * @param sourceToggles 수집 채널 스위치. 등록에 실린 적이 없으면 {@code null}이다
 * @param anilistMediaIds 시즌별 외부 작품 식별자. 미등록이면 {@code null}이고, 빈 목록은 계약이 만들지 않는다
 * @param tmdbSeriesId 한국어 회차 제목 수집용 시리즈 식별자. 비어 있으면 그 제목을 수집하지 않는다
 * @param blockSelection 생성할 블록 선택 집합. 빈 목록도 필수 재료 결손이다
 * @param musicSource 삽입곡 목록의 원천 선언 — 소스 토글과 다른 축이다
 * @param withdrawnAt 철회 시각. 비어 있으면 등록이 유효하다
 * @param withdrawnBy 철회한 어드민 이름. 철회 시각과 함께 서거나 함께 빈다
 * @param useSubtitle 얇은 회차는 자막으로 줄거리 만들기(자막 보충) 여부
 * @param subtitleBasis 자막으로 줄거리를 만들 회차 지정. 지정이 없으면 빈 목록과 비어 있는 시작점이다
 */
public record RegistrationSettingsResult(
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
   * 시즌별 외부 작품 식별자.
   *
   * <p>시즌마다 외부 식별자가 갈리는 장기 시리즈를 잇는 값이라 하나가 아니라 목록이다 — 단일 값으로 접으면 2기부터의 수집 대상이 사라진다.
   *
   * @param season 시즌 번호
   * @param mediaId 그 시즌의 외부 작품 식별자
   */
  public record AnilistMediaId(Integer season, Integer mediaId) {}

  /**
   * 수집 채널 스위치 — 「끌 수 있는 것」만 어휘에 있다.
   *
   * @param subs 자막 수집 여부. 등록에 실리지 않았으면 {@code null}이고 그것은 어댑터 기본값(끔)을 뜻한다
   * @param anilistImage 인물 이미지 수집 여부. 같은 규칙이다
   */
  public record SourceToggles(Boolean subs, Boolean anilistImage) {}

  /**
   * 자막으로 줄거리를 만들 회차 지정 — 편집 화면이 프리필한다. 등록 갱신이 전체 덮어쓰기라 이 값을 모르고 저장하면 사람이 고른 회차가 사라진다.
   *
   * @param ordinals 자막으로 지정한 통산 회차(오름차순)
   * @param fromOrdinal 「N화 이후」 시작점. 비어 있으면 없다
   */
  public record SubtitleBasis(List<Integer> ordinals, Integer fromOrdinal) {}
}
