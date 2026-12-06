package com.yris.admin.member;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 검색어·이메일·uid 가 로그에 남지 않는다(NFR-3 · LD-7, 케이스 68).
 *
 * <p>이메일 검색어를 본문에만 받는 이유가 «로그·APM 에 남지 않게»이므로, 서버가 스스로 그것을 찍지 않는지 실제 출력에서 본다.
 */
@ExtendWith(OutputCaptureExtension.class)
class MemberLogIT extends MemberIntegrationTest {

  @Test
  @DisplayName("케이스 68 — 이메일 검색과 그 회원 상세 뒤 로그에 그 이메일·uid 가 없다")
  void keepsQueryAndUidOutOfLogs(CapturedOutput output) {
    Member member =
        insertMember(
            MemberSpec.of("메일회원", 1, Instant.parse("2026-10-01T00:00:00Z"))
                .withEmail("yris.user@gmail.com"));

    Reply found = search("{\"by\":\"email\",\"q\":\"yris.user@gmail.com\"}");
    Reply detail = detail(member.uidText());

    assertThat(found.json().path("totalCount").asLong()).isEqualTo(1);
    assertThat(detail.status()).isEqualTo(200);
    assertThat(output.getAll())
        .doesNotContain("yris.user@gmail.com")
        .doesNotContain(member.uidText());
  }
}
