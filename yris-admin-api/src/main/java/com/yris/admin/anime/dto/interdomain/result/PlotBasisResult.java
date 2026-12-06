package com.yris.admin.anime.dto.interdomain.result;

import java.util.List;

/**
 * 회차별 줄거리 원천의 service 반환 — 회차 목록·개요 카드·잡 실행 카드가 같은 값을 읽는다.
 *
 * @param useSubtitle 얇은 회차는 자막으로 줄거리 만들기(자막 보충) 여부
 * @param subtitleBasis 자막으로 줄거리를 만들 회차 지정
 * @param episodes 회차 축 전량(통산 회차 오름차순). 등록 설정이 없거나 철회됐으면 비어 있다
 */
public record PlotBasisResult(
    boolean useSubtitle, SubtitleBasis subtitleBasis, List<Episode> episodes) {

  /** 등록 설정이 없거나 철회된 작품 — 그릴 회차 목록이 없다. */
  public static PlotBasisResult none() {
    return new PlotBasisResult(false, new SubtitleBasis(List.of(), null), List.of());
  }

  /**
   * @param ordinals 자막으로 지정한 통산 회차(오름차순)
   * @param fromOrdinal 「N화 이후」 시작점. 비어 있으면 없다
   */
  public record SubtitleBasis(List<Integer> ordinals, Integer fromOrdinal) {}

  /**
   * @param episodeOrdinal 통산 회차
   * @param state {@code wiki|subtitle}(원천이 정해졌다) 또는 {@code pending}(아직 수집하지 않아 정해지지 않았다)
   * @param reason 판정 사유. 판정이 없으면 비어 있다
   * @param wikiEnglishChars 판정 당시 위키 줄거리 영어 글자 수. 판정이 없으면 비어 있다
   */
  public record Episode(
      int episodeOrdinal, String state, String reason, Integer wikiEnglishChars) {}
}
