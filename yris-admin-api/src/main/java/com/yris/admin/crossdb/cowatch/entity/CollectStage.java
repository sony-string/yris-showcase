package com.yris.admin.crossdb.cowatch.entity;

/**
 * 마지막 수집이 실패한 단계 — 다시 받기는 {@code TMDB}, 다시 수집은 그 OTT({@code NETFLIX}·{@code TVING}·{@code
 * COUPANG_PLAY}).
 *
 * <p>작품 칸({@code cowatch_title.last_error_stage})은 {@code TMDB}만 쓴다. OTT 실패는 작품×OTT 상태 행에 남는다
 * (SPEC-FDH-409-admin §5.4). 옛 데이터의 작품 칸 {@code NETFLIX}는 읽지 않는다.
 */
public enum CollectStage {
  TMDB,
  NETFLIX,
  TVING,
  COUPANG_PLAY
}
