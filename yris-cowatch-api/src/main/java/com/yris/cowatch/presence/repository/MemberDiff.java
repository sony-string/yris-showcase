package com.yris.cowatch.presence.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 참여자 변화분.
 *
 * @param outcome 결과
 * @param version 목록 버전(바꿨으면 바꾼 뒤)
 * @param viewerCount 접속 사용자 수
 * @param hostUserId 스크립트가 읽은 지금 방장
 * @param hostVersion 지금 방장 버전
 * @param joined 마지막 발행 뒤 들어온 사용자
 * @param left 마지막 발행 뒤 나간 사용자
 * @param closingAt 빈 방 원소의 마감 — 확장으로 연결한 회원이 없어 곧 끝나는 방이면 그 시각, 아니면 null
 */
public record MemberDiff(
    Outcome outcome,
    long version,
    long viewerCount,
    UUID hostUserId,
    long hostVersion,
    List<UUID> joined,
    List<UUID> left,
    Instant closingAt) {

  /** 변화분 결과. */
  public enum Outcome {
    /** 방 상태가 없다. */
    ABSENT,
    /** 바뀐 것이 없다 — 아무것도 쓰지 않았다. */
    UNCHANGED,
    /** 목록 버전을 올렸다 — 들어오고 나간 사람, 방장, 빈 방 마감 중 하나가 바뀌었다. */
    CHANGED
  }
}
