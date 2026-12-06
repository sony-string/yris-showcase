package com.yris.cowatch.common.profile;

import java.util.Optional;
import java.util.UUID;

/**
 * 비회원의 방 이름 발급 — 비회원이 처음 들어오는 방마다 한 번 부른다. 꼴(낱말 + 6자리 식별 코드)과 언어 규칙은 비회원 토큰의 이름과 같다.
 *
 * <p>기본 프로파일은 core가 발급한다({@link CoreGuestNicknameIssuer}). {@code stub} 프로파일은 core 없이 짓는다.
 */
public interface GuestNicknameIssuer {

  /**
   * @param guestId 비회원 번호
   * @param acceptLanguage 입장 요청의 {@code Accept-Language} — 없으면 null(영어)
   * @return 새 이름. 받지 못했으면 빈 값이고 예외를 던지지 않는다 — 대신할 이름은 부르는 쪽이 정한다
   */
  Optional<DisplayName> issue(UUID guestId, String acceptLanguage);
}
