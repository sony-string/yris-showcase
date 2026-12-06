package com.yris.core.users.dto.api.external.response;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 표시 조회 응답의 0 채움 — 케이스 47.
 *
 * <p>저장은 숫자고 와이어는 여섯 자리 문자열이라 둘이 다르다. 변환이 빠진 경로가 생기면 저장값 {@code 123}이 {@code #123}으로 나가 같은 사용자의 코드가
 * 화면마다 달라진다 — 예외는 어디서도 나지 않는다.
 */
class UserProfileResponseTest {

  @Test
  @DisplayName("저장값을 여섯 자리로 0을 채워 싣는다")
  void padsStoredCodeToSixDigits() {
    assertThat(codeOf(0L)).isEqualTo("000000");
    assertThat(codeOf(123L)).isEqualTo("000123");
    assertThat(codeOf(999_999L)).isEqualTo("999999");
  }

  private static String codeOf(Long stored) {
    return UserProfileResponse.from("아리스", stored, "member@example.com").nicknameCode();
  }
}
