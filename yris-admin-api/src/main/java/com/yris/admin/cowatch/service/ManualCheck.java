package com.yris.admin.cowatch.service;

/**
 * 직접 링크 확인 답 한 줄(SPEC §3.5 {@code manualChecks}) — 어드민 확장이 {@code Videos}로 물어 온 값이다.
 *
 * @param parentShowId 그 회차가 속한 넷플릭스 작품. 넷플릭스가 답하지 않은 ID면 null
 * @param type 넷플릭스가 준 종류 — 판정에 쓰지 않는다(§5.3)
 */
record ManualCheck(long videoId, Long parentShowId, String type) {

  /** 이 답이 넷플릭스 작품 {@code netflixTitleId}의 회차라고 하는가. */
  boolean belongsTo(long netflixTitleId) {
    return parentShowId != null && parentShowId == netflixTitleId;
  }
}
