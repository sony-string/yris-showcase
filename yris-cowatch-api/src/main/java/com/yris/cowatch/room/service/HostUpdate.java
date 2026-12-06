package com.yris.cowatch.room.service;

/**
 * 방장 교체 조건부 UPDATE의 결과.
 *
 * @param outcome 판정
 * @param hostVersion {@code CHANGED}일 때 올린 버전. 그 밖은 -1
 */
public record HostUpdate(Outcome outcome, long hostVersion) {

  /** 판정. */
  public enum Outcome {
    /** 바꾸고 버전을 올렸다. */
    CHANGED,
    /** 조건(열린 방·대상이 지금 방장 아님·기대 버전)이 어긋나 바꾸지 않았다. */
    UNCHANGED,
    /** 호출자가 허용하지 않았는데 대상이 이 방이 아닌 열린 방의 방장이라 바꾸지 않았다. */
    HOST_ELSEWHERE
  }

  static HostUpdate changed(long hostVersion) {
    return new HostUpdate(Outcome.CHANGED, hostVersion);
  }

  static HostUpdate of(Outcome outcome) {
    return new HostUpdate(outcome, -1);
  }
}
