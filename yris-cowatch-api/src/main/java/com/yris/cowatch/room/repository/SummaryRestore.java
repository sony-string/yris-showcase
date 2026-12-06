package com.yris.cowatch.room.repository;

/** 요약만 빠진 방 되살리기의 결과. */
public enum SummaryRestore {
  /** 요약·필터 집합·작품 집계를 되살렸다. */
  RESTORED,
  /** 요약이 이미 있다 — 다른 경로가 먼저 되살렸다. */
  EXISTS,
  /** 방 상태가 없다 — 방이 끝났다. */
  ABSENT
}
