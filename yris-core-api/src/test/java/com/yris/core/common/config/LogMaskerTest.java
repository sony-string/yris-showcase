package com.yris.core.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class LogMaskerTest {

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "Authorization: Bearer abc.def | Authorization: Bearer [token]",
        "token eyJhbGciOi.eyJzdWIiOi.c2lnbmF0dXJl end | token [token] end",
        "ticket eyJhbGciOiJkaXIi..aXY.Y2lwaGVy.dGFn end | ticket [token] end",
        "token eyJa.b.c. 다음 문장 | token [token]. 다음 문장"
      })
  @DisplayName("Bearer 값·JWT·JWE 모양을 가린다")
  void masksTokens(String text, String masked) {
    assertThat(LogMasker.mask(text)).isEqualTo(masked);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "headers={Cookie=yris_rt=abc; yris_vid=1, Accept=*/*}"
            + " | headers={Cookie=[masked], Accept=*/*}",
        "Set-Cookie: yris_ticket=abc; Path=/auth; HttpOnly"
            + " | Set-Cookie: [masked]; Path=/auth; HttpOnly",
        "failed yris_oauth_state=s-1 now | failed yris_oauth_state=[masked] now",
        "yris_rt=eyJa.b.c Authorization: Bearer eyJa.b.c | yris_rt=[token] Authorization: Bearer [token]",
        "authorization: Basic dXNlcjpwYXNz | authorization: [masked]",
        "body={\"refreshToken\":\"opaque\",\"animeId\":3}"
            + " | body={\"refreshToken\":\"[masked]\",\"animeId\":3}"
      })
  @DisplayName("글 안의 민감 키 값도 맵 덤프·헤더·키=값 꼴 모두 가리고, 이미 가린 값은 그대로 둔다")
  void masksSensitiveKeysInText(String text, String masked) {
    assertThat(LogMasker.mask(text)).isEqualTo(masked);
  }

  @Test
  @DisplayName("Bearer 뒤 값만 가리고 닫는 따옴표와 이어지는 헤더는 남긴다")
  void keepsHeadersAfterBearer() {
    assertThat(LogMasker.mask("[Authorization:\"Bearer abc\", Accept:\"x\"]"))
        .isEqualTo("[Authorization:\"Bearer [token]\", Accept:\"x\"]");
  }

  @Test
  @DisplayName("웹훅 발송 실패 예외 문구의 Slack 웹훅 비밀 경로를 가린다")
  void masksSlackWebhookPath() {
    String text =
        "404 Not Found from POST https://hooks.slack.com/services/T0AAA/B0BBB/abcdefSECRET123";

    assertThat(LogMasker.mask(text))
        .isEqualTo("404 Not Found from POST https://hooks.slack.com/services/[masked]");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "animeId=3 at 12:00:03 count 52",
        "RT 블랙리스트 조회 실패 — jti=0192f3a1-c4d2-7e8a-9b0c-1d2e3f405162",
        "레이트리밋 카운터 접근 실패 — rule=visitor-inquiry",
        "visitor yris_vid=0192f3a1-c4d2-7e8a-9b0c-1d2e3f405162"
      })
  @DisplayName("민감 값이 없는 글은 그대로 둔다")
  void keepsPlainText(String text) {
    assertThat(LogMasker.mask(text)).isEqualTo(text);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "Authorization",
        "authorization",
        "Cookie",
        "Set-Cookie",
        "yris_rt",
        "yris_grt",
        "refreshToken"
      })
  @DisplayName("민감 키의 값은 통째로 가린다")
  void masksSensitiveKeys(String key) {
    assertThat(LogMasker.pair(key, "value")).isEqualTo(LogMasker.MASKED);
  }

  @Test
  @DisplayName("다른 키의 글 값은 토큰만 가리고, 글이 아닌 값은 그대로다")
  void masksOnlyTokensOfOtherKeys() {
    assertThat(LogMasker.pair("detail", "Bearer abc")).isEqualTo("Bearer [token]");
    assertThat(LogMasker.pair("animeId", 3L)).isEqualTo(3L);
  }
}
