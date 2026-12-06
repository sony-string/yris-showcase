package com.yris.admin.animemeta.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 탭 상단 한 장 — 제목 4축 · 잔량 3종 · 반영 실행 가능 여부.
 *
 * @param titles 작품 제목 4축. 수집 방식이 붙는 축은 한국어 하나뿐이다
 * @param pending 남은 처리 대상 3종
 * @param applyAvailable 수집분 반영 실행을 화면에 낼 수 있는가
 */
public record AnimeMetaSummaryResponse(Titles titles, Pending pending, boolean applyAvailable) {

  /**
   * 작품 제목 4축.
   *
   * <p>한국어만 값·수집 방식 묶음이고 나머지 셋은 문자열이다 — 계약이 유래를 싣는 작품 축 값이 한국어 하나뿐이라 나머지에는 실을 것이 없다. 그 비대칭이 곧 화면에서
   * 한국어에만 교정 입력이 서는 이유다.
   *
   * @param ko 한국어 제목과 수집 방식
   * @param nativeTitle 원어(일본어) 제목 — 와이어 이름은 {@code native}다. 자바 예약어라 필드 이름만 다르게 둔다
   * @param romaji 로마자 제목
   * @param english 영어 제목 — 파이프라인 수집값(AniList)
   * @param englishServing 운영 DB 영어 제목 — 작품 관리 화면이 쓴 값. 비면 {@code null}
   * @param englishDiverged 두 영어 제목이 둘 다 있고 서로 다를 때만 참 — 작품 관리 표시 정보와 같은 판정이다
   */
  public record Titles(
      Title ko,
      @JsonProperty("native") String nativeTitle,
      String romaji,
      String english,
      String englishServing,
      boolean englishDiverged) {}

  /**
   * 제목 한 칸과 그 수집 방식.
   *
   * @param value 제목 값. {@code null}이면 미확보다
   * @param provenance 수집 방식 — 자동 수집인가 수기 교정인가. 값과 함께 서거나 함께 빈다
   */
  public record Title(String value, String provenance) {}

  /**
   * 남은 처리 대상.
   *
   * @param titleKoMissing 한국어 제목이 아직 없는 칸의 수
   * @param notApplied 수집값이 서빙에 닿지 않은 회차 수
   * @param sourceMappingUnresolved 아직 회차에 붙지 못한 소스 항목 수
   */
  public record Pending(long titleKoMissing, long notApplied, long sourceMappingUnresolved) {}
}
