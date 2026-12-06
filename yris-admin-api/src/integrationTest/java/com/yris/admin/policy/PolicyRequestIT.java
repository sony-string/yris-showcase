package com.yris.admin.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 경로 값 검증과 세션 — 진짜 포트에서 인증 인터셉터·전역 오류 처리를 그대로 탄다(SPEC §4 케이스 6·7). */
class PolicyRequestIT extends PolicyIntegrationTest {

  /** 경로 6개 — 메서드와 경로 틀. {@code {slug}}·{@code {version}}을 갈아 끼운다. */
  private static final List<String[]> ROUTES =
      List.of(
          new String[] {"GET", "/v1/policies"},
          new String[] {"GET", "/v1/policies/{slug}/versions/{version}"},
          new String[] {"POST", "/v1/policies/{slug}/versions"},
          new String[] {"PUT", "/v1/policies/{slug}/versions/{version}"},
          new String[] {"DELETE", "/v1/policies/{slug}/versions/{version}"},
          new String[] {"POST", "/v1/policies/{slug}/versions/{version}/publish"});

  @Test
  @DisplayName("케이스 6 — slug=cookies·version=0·version=abc 는 경로마다 400 invalid-request")
  void rejectsInvalidPathValues() {
    privacyV1();
    for (String[] route : ROUTES) {
      if (!route[1].contains("{slug}")) {
        continue;
      }
      List<String> paths =
          route[1].contains("{version}")
              ? List.of(
                  path(route[1], "cookies", "2"),
                  path(route[1], PRIVACY, "0"),
                  path(route[1], PRIVACY, "abc"))
              : List.of(path(route[1], "cookies", "2"));
      for (String path : paths) {
        Reply reply = send(route[0], path, "PUT".equals(route[0]) ? "{}" : null, KYP);
        assertThat(reply.status()).as("%s %s", route[0], path).isEqualTo(400);
        assertThat(reply.type()).as("%s %s", route[0], path).isEqualTo("invalid-request");
      }
    }
    assertThat(draftRows()).isEmpty();
    assertThat(coreCount("policy")).isOne();
  }

  @Test
  @DisplayName("케이스 7 — 세션 없이 경로 6개 각각 401 unauthenticated")
  void rejectsWithoutSession() {
    privacyV1();
    for (String[] route : ROUTES) {
      String path = path(route[1], PRIVACY, "1");
      Reply reply = send(route[0], path, "PUT".equals(route[0]) ? "{}" : null, null);
      assertThat(reply.status()).as("%s %s", route[0], path).isEqualTo(401);
      assertThat(reply.type()).as("%s %s", route[0], path).isEqualTo("unauthenticated");
    }
    assertThat(draftRows()).isEmpty();
    assertThat(coreVersionCount(PRIVACY)).isOne();
  }

  private static String path(String template, String slug, String version) {
    return template.replace("{slug}", slug).replace("{version}", version);
  }
}
