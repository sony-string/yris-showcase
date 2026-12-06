package com.yris.cowatch.room.dto.interdomain.result;

import java.util.UUID;

/**
 * 방장 교체 결과 — 실시간 접속 기능이 받아 위임 기록 여부를 정한다.
 *
 * <p>돌려받은 방장이 요청한 대상인지, 버전이 기대값보다 큰지는 호출자가 본다 — 이 호출이 RDS를 이겼어도, 다른 교체가 먼저 반영됐어도 (방장, 버전)은 늘 Redis의
 * 지금 값이다.
 *
 * <p>{@code changeHostUnlessHostingElsewhere}에서 대상이 이 방이 아닌 열린 방의 방장이면 아무것도 바꾸지 않고 {@link
 * Outcome#HOST_ELSEWHERE}다 — 사건도 내지 않으며 (방장, 버전)은 비어 있다.
 *
 * @param outcome 이 호출이 RDS를 바꿨거나 Redis를 옮겼으면 {@link Outcome#CHANGED}
 * @param hostId 지금 방장. {@code HOST_ELSEWHERE}면 null
 * @param hostVersion 지금 방장 버전. {@code HOST_ELSEWHERE}면 -1
 */
public record HostChangeResult(Outcome outcome, UUID hostId, long hostVersion) {

  /** 대상이 다른 열린 방의 방장이라 바꾸지 않은 결과. */
  public static HostChangeResult hostElsewhere() {
    return new HostChangeResult(Outcome.HOST_ELSEWHERE, null, -1);
  }

  /** 결과 종류. */
  public enum Outcome {
    CHANGED,
    SAME,
    /** 대상이 이 방이 아닌 열린 방의 방장이라 바꾸지 않았다 — 위임이 다음 후보로 넘어간다. */
    HOST_ELSEWHERE
  }
}
