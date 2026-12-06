package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 실시간 연결 수준의 오류 종류 — 방 판정(방 도메인 오류)과 따로 둔다. {@code detail}은 싣지 않는다.
 *
 * <p>{@code unauthenticated}·{@code internal-error}는 공통 오류 카탈로그의 것을 그대로 쓴다.
 */
public enum RealtimeErrorCode implements ErrorCode {

  /** 클라이언트 송신 하트비트가 0(헤더 없음 포함)이거나 10000ms를 넘는 접속. */
  HEARTBEAT_REQUIRED("heartbeat-required", HttpStatus.BAD_REQUEST, "하트비트 설정이 필요합니다"),

  /** 이미 방 다섯 개를 구독 중인 연결의 새 방 구독. 연결은 유지한다. */
  CONNECTION_ROOM_LIMIT_REACHED(
      "connection-room-limit-reached", HttpStatus.CONFLICT, "한 연결에서 구독할 수 있는 방 수를 넘었습니다"),

  /** 수신 프레임이 연결당 속도 한도를 넘어 버린 통지. 넘침이 이어지면 같은 사유로 1008 종료. */
  FRAME_RATE_EXCEEDED("frame-rate-exceeded", HttpStatus.TOO_MANY_REQUESTS, "메시지를 너무 빠르게 보냈습니다"),

  /** 같은 IP의 티어표 세션이 이 서버의 상한에 닿은 접속. 새 접속을 거부하고 앞 연결은 그대로 둔다. */
  TOO_MANY_CONNECTIONS("too-many-connections", HttpStatus.TOO_MANY_REQUESTS, "연결이 너무 많습니다"),

  /** 이미 구독 두 개를 가진 티어표 세션의 새 구독. 연결은 유지한다. */
  CONNECTION_SUBSCRIPTION_LIMIT_REACHED(
      "connection-subscription-limit-reached", HttpStatus.CONFLICT, "한 연결에서 구독할 수 있는 수를 넘었습니다");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  RealtimeErrorCode(String slug, HttpStatus status, String title) {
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
