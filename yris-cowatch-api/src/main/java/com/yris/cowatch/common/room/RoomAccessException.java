package com.yris.cowatch.common.room;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;
import java.util.Map;
import org.springframework.http.HttpHeaders;

/**
 * 방 도메인 거부 — 권한 판정({@link RoomAccess})과 방 생성·입장·쓰기 포트가 함께 던진다.
 *
 * <p>HTTP 상태·본문은 오류 advice가 {@link RoomErrorCode}로 정하고, STOMP 거부는 같은 오류 종류로 세션에 통지한다.
 */
public class RoomAccessException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  private final transient Map<String, Object> extensions;
  private final transient HttpHeaders headers;

  public RoomAccessException(RoomErrorCode errorCode) {
    this(errorCode, Map.of(), HttpHeaders.EMPTY);
  }

  private RoomAccessException(
      RoomErrorCode errorCode, Map<String, Object> extensions, HttpHeaders headers) {
    super(errorCode, null);
    this.extensions = extensions;
    this.headers = headers;
  }

  /**
   * 기대한 방장 버전이 지금과 다르다.
   *
   * @param currentHostVersion 지금 방장 버전 — 본문 확장 필드 {@code currentHostVersion}로 싣는다
   */
  public static RoomAccessException hostVersionStale(long currentHostVersion) {
    return new RoomAccessException(
        RoomErrorCode.HOST_VERSION_STALE,
        Map.of("currentHostVersion", currentHostVersion),
        HttpHeaders.EMPTY);
  }

  /**
   * 비번방 입장 코드를 창 안에 한도만큼 틀렸다. 남은 시도 횟수는 싣지 않는다.
   *
   * @param retryAfterMs 창이 끝날 때까지 남은 ms(최소 1) — 본문 확장 필드 {@code retryAfterMs}와, 초 단위로 올린 {@code
   *     Retry-After} 헤더(최소 1)로 싣는다
   */
  public static RoomAccessException joinAttemptsExceeded(long retryAfterMs) {
    long millis = Math.max(1, retryAfterMs);
    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(1, (millis + 999) / 1000)));
    return new RoomAccessException(
        RoomErrorCode.JOIN_ATTEMPTS_EXCEEDED,
        Map.of("retryAfterMs", millis),
        HttpHeaders.readOnlyHttpHeaders(headers));
  }

  @Override
  public RoomErrorCode errorCode() {
    return (RoomErrorCode) super.errorCode();
  }

  @Override
  public Map<String, Object> extensions() {
    return extensions;
  }

  @Override
  public HttpHeaders responseHeaders() {
    return headers;
  }
}
