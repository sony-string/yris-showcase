package com.yris.admin.noticesnackbar.service;

import com.yris.admin.noticesnackbar.exception.NoticeSnackbarException;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 공지 스낵바 본문의 선검증·정규화(core-web #237 계약). 어긋나면 400 {@code invalid-request}이고 {@code field}가 어긴 칸이다.
 *
 * <p>글자 수는 <strong>코드 포인트</strong>로 센다 — 표 검사({@code char_length})와 어드민 웹의 글자 수 세기와 같은 잣대다(계약 «검증
 * 세부»). {@code String.length()}(UTF-16 단위)로 세면 이모지가 2자로 잡혀 화면이 받는 200자를 서버가 거절한다. 문구·주소 모두 앞뒤 공백을
 * 걷은 뒤 세고, 걷은 값을 저장한다.
 */
final class NoticeSnackbarRequestValidator {

  /** 서버 안전 상한 — 화면 글자 수 제한은 없다(어드민 화면은 «폰에서 약 26자 넘으면 …» 안내만 한다). */
  static final int MESSAGE_MAX_LENGTH = 200;

  static final int URL_MAX_LENGTH = 2048;

  /**
   * {@code http://}·{@code https://} 절대 주소 — 스킴 뒤에 호스트 자리가 비지 않아야 하고, 어디에도 공백·제어 문자가 없어야 한다. 스킴
   * 대소문자는 가리지 않는다. 상대 경로·{@code //host}·{@code javascript:} 등은 모두 여기서 떨어진다.
   */
  private static final Pattern HTTP_URL =
      Pattern.compile(
          "^(?i:https?)://[^\\s\\p{Cntrl}/?#]+(?:[/?#][^\\s\\p{Cntrl}]*)?$",
          Pattern.UNICODE_CHARACTER_CLASS);

  private NoticeSnackbarRequestValidator() {}

  /** 앞뒤 공백을 걷어 1~200자(코드 포인트). 걷은 값을 돌려준다(저장값). */
  static String message(JsonNode node) {
    String message = requiredString("message", node);
    if (codePoints(message) > MESSAGE_MAX_LENGTH) {
      throw NoticeSnackbarException.invalidRequest(
          "message", "must be at most %d characters".formatted(MESSAGE_MAX_LENGTH));
    }
    return message;
  }

  /** 앞뒤 공백을 걷어 2048자(코드 포인트) 이하의 http(s) 절대 주소. 걷은 값을 돌려준다(저장값). */
  static String url(JsonNode node) {
    String url = requiredString("url", node);
    if (codePoints(url) > URL_MAX_LENGTH) {
      throw NoticeSnackbarException.invalidRequest(
          "url", "must be at most %d characters".formatted(URL_MAX_LENGTH));
    }
    if (!HTTP_URL.matcher(url).matches()) {
      throw NoticeSnackbarException.invalidRequest(
          "url", "must be an absolute http:// or https:// address");
    }
    return url;
  }

  /** 불리언 본문 칸 — 문자열 {@code "true"}·숫자·null·없음은 거절한다. */
  static boolean enabled(JsonNode node) {
    if (node == null || !node.isBoolean()) {
      throw NoticeSnackbarException.invalidRequest("enabled", "must be a boolean");
    }
    return node.asBoolean();
  }

  private static int codePoints(String value) {
    return value.codePointCount(0, value.length());
  }

  private static String requiredString(String field, JsonNode node) {
    if (node == null || !node.isString()) {
      throw NoticeSnackbarException.invalidRequest(field, "must be a string");
    }
    String value = node.stringValue().strip();
    if (value.isEmpty()) {
      throw NoticeSnackbarException.invalidRequest(field, "is required");
    }
    return value;
  }
}
