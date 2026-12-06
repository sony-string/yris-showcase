package com.yris.cowatch.room.service;

import com.yris.cowatch.common.exception.InvalidRequestException;

/**
 * 방제 형식 — 앞뒤 공백을 걷은 뒤 코드 포인트 1~상한자, 제어 문자·줄·문단 구분자 없음. 이모지는 허용한다.
 *
 * <p>길이를 {@code @Size}가 아니라 코드 포인트로 센다. {@code @Size}는 UTF-16 단위를 세어 이모지 하나를 두 글자로 본다.
 */
final class RoomTitles {

  private RoomTitles() {}

  /**
   * @param raw 요청 방제
   * @param maxLength 코드 포인트 상한
   * @return 저장할 값(앞뒤 공백을 걷은 방제)
   * @throws InvalidRequestException 형식 위반
   */
  static String normalize(String raw, int maxLength) {
    if (raw == null) {
      throw new InvalidRequestException();
    }
    String title = raw.strip();
    int length = title.codePointCount(0, title.length());
    if (length < 1 || length > maxLength) {
      throw new InvalidRequestException();
    }
    boolean forbidden =
        title
            .codePoints()
            .anyMatch(
                c -> {
                  int type = Character.getType(c);
                  return type == Character.CONTROL
                      || type == Character.LINE_SEPARATOR
                      || type == Character.PARAGRAPH_SEPARATOR;
                });
    if (forbidden) {
      throw new InvalidRequestException();
    }
    return title;
  }
}
