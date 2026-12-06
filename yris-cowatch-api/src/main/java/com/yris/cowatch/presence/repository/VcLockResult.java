package com.yris.cowatch.presence.repository;

/** 시청자 수 잠금 결과. */
public enum VcLockResult {
  /** 잡았다. */
  ACQUIRED,
  /** 다른 서버가 쥐고 있다 — 확인 발행을 잠금이 풀릴 때로 미뤘다. */
  BUSY
}
