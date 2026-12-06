package com.yris.admin.anime.dto.api.external.response;

import java.util.List;

/**
 * 회차별 줄거리 원천 — 회차 목록·개요 카드·잡 실행 카드가 이 응답 하나를 함께 읽는다(ARCH-FDH-135 §6 D-13).
 *
 * <p>수집 전 회차가 자동인지 자막 지정인지는 이 응답이 가르지 않는다 — 화면이 {@code subtitleBasis}로 가른다. 편집 중인 지정이 저장 전에도 칸에 보여야
 * 하기 때문이다.
 *
 * @param useSubtitle 얇은 회차는 자막으로 줄거리 만들기(자막 보충) 여부
 * @param subtitleBasis 저장된 회차 지정
 * @param episodes 회차 축 전량(통산 회차 오름차순). 등록 설정이 없거나 철회됐으면 비어 있다
 */
public record PlotBasisResponse(
    boolean useSubtitle, SubtitleBasis subtitleBasis, List<Episode> episodes) {

  /**
   * @param ordinals 자막으로 지정한 통산 회차(오름차순)
   * @param fromOrdinal 「N화 이후」 시작점. 비어 있으면 없다
   */
  public record SubtitleBasis(List<Integer> ordinals, Integer fromOrdinal) {}

  /**
   * @param episodeOrdinal 통산 회차
   * @param state {@code wiki|subtitle}(원천이 정해졌다) 또는 {@code pending}(아직 정해지지 않았다)
   * @param reason 판정 사유. 판정이 없으면 비어 있다
   * @param wikiEnglishChars 판정 당시 위키 줄거리 영어 글자 수. 판정이 없으면 비어 있다
   */
  public record Episode(
      int episodeOrdinal, String state, String reason, Integer wikiEnglishChars) {}
}
