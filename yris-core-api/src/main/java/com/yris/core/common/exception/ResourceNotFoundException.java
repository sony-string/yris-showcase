package com.yris.core.common.exception;

/**
 * 요청한 리소스가 없거나 공개 대상이 아닐 때.
 *
 * <p>"존재하지 않음"과 "미게시"를 <strong>같은 404</strong>로 수렴시키는 것이 계약이다 — 미게시 편성에 200 + 빈 응답을 주면 아직 공개하지 않은
 * 편성의 존재가 slug만으로 노출된다.
 *
 * <p>web 예외 타입({@code ResponseStatusException})을 service가 던지지 않도록 도메인 중립 예외를 두고, HTTP 매핑은 {@link
 * ResourceNotFoundHandler}가 진다.
 */
public class ResourceNotFoundException extends RuntimeException {

  public ResourceNotFoundException(String message) {
    super(message);
  }
}
