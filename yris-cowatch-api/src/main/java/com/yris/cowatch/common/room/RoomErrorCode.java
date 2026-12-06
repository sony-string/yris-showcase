package com.yris.cowatch.common.room;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 방 도메인 오류 슬러그(같이보기 공통 인터페이스 계약 오류 슬러그 절). 슬러그·상태는 계약 값 그대로다.
 *
 * <p>동기화·채팅이 인터셉터와 핸들러에서 같은 슬러그로 거부할 수 있게 {@code common}에 둔다. 문구는 고정이고 입력값을 싣지 않는다 — 금칙어 거부는 어떤 낱말에
 * 걸렸는지 알려 주면 그것이 곧 우회 표기를 찾는 탐침이 된다.
 */
public enum RoomErrorCode implements ErrorCode {
  ROOM_NOT_FOUND("room-not-found", HttpStatus.NOT_FOUND, "방을 찾을 수 없습니다"),
  ROOM_ENDED("room-ended", HttpStatus.CONFLICT, "종료된 방입니다"),
  NOT_A_MEMBER("not-a-member", HttpStatus.FORBIDDEN, "방 참여자가 아닙니다"),
  NOT_HOST("not-host", HttpStatus.FORBIDDEN, "방장만 할 수 있습니다"),

  /** 응답에 확장 필드 {@code currentHostVersion}을 싣는다 — 받은 쪽은 스냅샷을 다시 받는다. */
  HOST_VERSION_STALE("host-version-stale", HttpStatus.CONFLICT, "방장이 바뀌었습니다"),

  KICKED("kicked", HttpStatus.FORBIDDEN, "강퇴된 방입니다"),
  INVALID_DESTINATION("invalid-destination", HttpStatus.FORBIDDEN, "허용되지 않는 목적지입니다"),

  /** 형식은 맞지만 그 값으로는 방을 만들 수 없다 — 형식 위반의 400과 가른다. */
  ANIME_NOT_SUPPORTED(
      "anime-not-supported", HttpStatus.UNPROCESSABLE_CONTENT, "같이보기를 지원하지 않는 작품입니다"),

  EPISODE_RANGE_INVALID(
      "episode-range-invalid", HttpStatus.UNPROCESSABLE_CONTENT, "회차 범위가 올바르지 않습니다"),
  ROOM_TITLE_REJECTED(
      "room-title-rejected", HttpStatus.UNPROCESSABLE_CONTENT, "방 제목에 사용할 수 없는 표현이 있습니다"),
  HOST_ROOM_LIMIT_REACHED("host-room-limit-reached", HttpStatus.CONFLICT, "이미 방장인 방이 있습니다"),
  ROOM_CREATION_IN_PROGRESS("room-creation-in-progress", HttpStatus.CONFLICT, "방을 만드는 중입니다"),

  /** 비번방 입장 코드 불일치 또는 비참여자의 코드 누락 — 둘은 응답으로 가르지 않고 서버 로그의 결과로만 가른다. */
  JOIN_CONDITION_FAILED("join-condition-failed", HttpStatus.FORBIDDEN, "입장 코드가 맞지 않습니다"),

  /** 사용자가 창 안에 비번방 코드를 한도만큼 틀렸다 — 응답에 남은 창(retryAfterMs)과 Retry-After를 싣고, 남은 횟수는 싣지 않는다. */
  JOIN_ATTEMPTS_EXCEEDED(
      "join-attempts-exceeded", HttpStatus.TOO_MANY_REQUESTS, "입장 코드 시도 횟수를 넘었습니다"),

  /** 방 상태·방장 여부와 무관하게 먼저 거부한다 — 사용자 ID를 싣지 않는다. */
  CANNOT_KICK_SELF("cannot-kick-self", HttpStatus.UNPROCESSABLE_CONTENT, "자기 자신은 강퇴할 수 없습니다");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  RoomErrorCode(String slug, HttpStatus status, String title) {
    this.slug = slug;
    this.status = status;
    this.title = title;
  }

  @Override
  public String slug() {
    return slug;
  }

  @Override
  public HttpStatus status() {
    return status;
  }

  @Override
  public String title() {
    return title;
  }
}
