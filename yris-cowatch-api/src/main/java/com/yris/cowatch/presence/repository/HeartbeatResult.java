package com.yris.cowatch.presence.repository;

/** 생존 갱신 결과. */
public enum HeartbeatResult {
  /** 이어진 갱신이다. */
  OK,
  /** 점수가 없었거나 재구축 기준보다 오래됐다 — 로컬 표로 다시 쓴다. */
  MISSING
}
