package com.yris.cowatch.presence.repository;

import java.util.UUID;

/**
 * 유예 원소 판정.
 *
 * @param outcome 결과
 * @param absentHostId {@code PROCEED}일 때 부재 방장
 * @param hostVersion {@code PROCEED}일 때 유예를 건 때의 방장 버전
 * @param resolveTo {@code PROCEED}일 때 보류 해소 대상. 없으면 null
 * @param score {@code PROCEED}·{@code EMPTY_FIRST}일 때 읽은 점수
 * @param createdRoomGrace 방을 만들 때 건 유예인지 — {@code PROCEED}·{@code EMPTY_FIRST}·{@code
 *     HOST_BACK}·{@code ROOM_ABSENT}일 때 유예 기록에서 읽는다
 */
public record GraceClaim(
    Outcome outcome,
    UUID absentHostId,
    long hostVersion,
    UUID resolveTo,
    String score,
    boolean createdRoomGrace) {

  /** 방을 만들 때 건 유예가 아닌 판정. */
  public GraceClaim(
      Outcome outcome, UUID absentHostId, long hostVersion, UUID resolveTo, String score) {
    this(outcome, absentHostId, hostVersion, resolveTo, score, false);
  }

  /** 판정 결과. */
  public enum Outcome {
    /** 원소가 없다. */
    GONE,
    /** 아직 마감 전이다. */
    NOT_DUE,
    /** 방 상태가 없다 — 원소 셋·유예 기록을 지웠다. */
    ROOM_ABSENT,
    /** 유예 기록이 없다 — 원소를 지웠다. */
    STALE,
    /** 유예 기록이 지금 방장과 어긋난다 — 기록과 원소를 지우고 복구 표시·원소를 남겼다. */
    STALE_HOST,
    /** 부재 방장이 돌아왔다 — 기록과 원소를 지웠다. */
    HOST_BACK,
    /** 빈 방 마감도 지났다 — 빈 방이 이긴다. */
    EMPTY_FIRST,
    /** 위임 처리기를 부른다. */
    PROCEED
  }

  static GraceClaim of(Outcome outcome) {
    return new GraceClaim(outcome, null, 0, null, null);
  }
}
