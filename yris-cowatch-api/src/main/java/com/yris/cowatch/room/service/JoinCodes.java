package com.yris.cowatch.room.service;

import java.util.regex.Pattern;

/**
 * 비번방 입장 코드 형식 — ASCII 영문 대소문자·숫자 4~20자, 대소문자 구분, 앞뒤 공백을 정리하지 않는다(글자 하나가 값이다).
 *
 * <p>검사는 서비스가 한다 — 공개방 입장은 코드를 무시해야 해서 요청 DTO에 어노테이션으로 걸 수 없다. 웹도 같은 정규식을 쓴다.
 */
final class JoinCodes {

  private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9]{4,20}");

  /** 형식 위반 400의 detail — 어느 필드인지만 적고 값은 싣지 않는다. */
  static final String INVALID_DETAIL = "joinCode 형식이 올바르지 않습니다";

  /** 형식 위반을 로그·지표에 남길 때의 결과 이름. */
  static final String FORMAT_INVALID = "FORMAT_INVALID";

  private JoinCodes() {}

  /**
   * @param code 입장 코드
   * @return 있고 형식에 맞으면 true
   */
  static boolean valid(String code) {
    return code != null && FORMAT.matcher(code).matches();
  }
}
