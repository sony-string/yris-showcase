package com.yris.cowatch.presence.repository;

/** 방 키 청소 결과. */
public enum PurgeResult {
  /** 지웠다. */
  PURGED,
  /** 방이 다시 열려 있어 건너뛰었다. */
  SKIPPED
}
