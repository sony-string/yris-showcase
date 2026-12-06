package com.yris.admin.common.exception;

import java.io.Serial;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.Getter;

/**
 * 실패 응답으로 접히는 예외의 공통 베이스.
 *
 * <p>HTTP 상태·슬러그를 {@link ErrorCode} 하나로 들고 다니므로, 응답을 조립하는 어드바이스는 이 타입만 알면 된다 — 도메인 예외가 늘어도 어드바이스는
 * 그대로다.
 *
 * @see GlobalExceptionHandler
 */
@Getter
public abstract class YrisException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final transient ErrorCode errorCode;

  /**
   * ProblemDetail에 함께 실릴 확장 필드. 없으면 빈 맵이다.
   *
   * <p>확장 필드가 필요한 실패가 있다 — {@code registration-contract-rejected}는 발급된 작품 식별자를 실어 보내야 화면이 그 미완성 등록을
   * 회수한다. 그 값을 {@code detail} 문자열에 섞으면 클라이언트가 파싱해야 하므로 필드로 낸다.
   */
  private final transient Map<String, Object> properties;

  protected YrisException(ErrorCode errorCode, String detail) {
    this(errorCode, detail, Map.of());
  }

  protected YrisException(ErrorCode errorCode, String detail, Map<String, Object> properties) {
    super(detail);
    this.errorCode = errorCode;
    // Map.copyOf 를 쓰지 않는다 — 값이 null 인 확장 필드를 거부한다. 「아직 담당자가 없다」처럼
    // 값 없음이 곧 정보인 자리가 있고, 키가 사라지면 화면은 그것을 「서버가 안 내려줬다」와 구별하지 못한다.
    this.properties = Collections.unmodifiableMap(new LinkedHashMap<>(properties));
  }
}
