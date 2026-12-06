package com.yris.cowatch.common.usage;

import com.yris.cowatch.common.exception.VisitorIdRequiredException;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 방문자 번호 헤더 {@code X-Yris-Visitor-Id} — core-api가 발급한 방문자 UUID를 웹·확장이 실어 보낸다.
 *
 * <p>이 서버는 번호를 만들지 않는다. 받은 값은 사건 기록에 쓰고, 응답·권한 판단에는 티어표(주인 확인·좋아요·신고자 구분·레이트리밋)에서만 쓴다 — 그때도 다른 사람의
 * 번호는 응답에 싣지 않는다.
 */
public final class VisitorIds {

  /** 요청 헤더·STOMP CONNECT 네이티브 헤더 이름. STOMP 헤더는 대소문자를 가리므로 이 철자만 읽는다. */
  public static final String HEADER = "X-Yris-Visitor-Id";

  /**
   * 8-4-4-4-12 16진. {@link UUID#fromString}만으로는 {@code 1-2-3-4-5} 같은 짧은 묶음도 받아 주므로 형식을 먼저 본다 —
   * core-api와 같은 규칙이다.
   */
  private static final Pattern FORMAT =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  private VisitorIds() {}

  /**
   * @param raw 헤더 값
   * @return 형식에 맞으면 소문자로 접은 UUID, 아니면(없음·빈 값·공백·중괄호 포함) 빈 값
   */
  public static Optional<UUID> parse(String raw) {
    if (raw == null || !FORMAT.matcher(raw).matches()) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(raw.toLowerCase(Locale.ROOT)));
  }

  /**
   * @param raw 헤더 값
   * @return 소문자로 접은 UUID
   * @throws VisitorIdRequiredException 없거나 형식이 틀리면
   */
  public static UUID require(String raw) {
    return parse(raw).orElseThrow(VisitorIdRequiredException::new);
  }
}
