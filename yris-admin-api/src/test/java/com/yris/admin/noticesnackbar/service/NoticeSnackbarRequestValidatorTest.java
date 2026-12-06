package com.yris.admin.noticesnackbar.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.noticesnackbar.exception.NoticeSnackbarException;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 공지 스낵바 본문 검증 — 문구 1~200자(앞뒤 공백 제거 뒤), 주소 http(s) 절대 주소·2048자 이하, 스위치 불리언(core-web #237 계약). */
class NoticeSnackbarRequestValidatorTest {

  private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

  @Test
  @DisplayName("문구는 앞뒤 공백을 걷어 돌려준다 — 안쪽 공백·줄바꿈은 그대로다")
  void stripsMessage() {
    assertThat(NoticeSnackbarRequestValidator.message(JSON.stringNode("  설문 참여　해 주세요 \n")))
        .isEqualTo("설문 참여　해 주세요");
  }

  @Test
  @DisplayName("문구 200자는 받고 201자는 400이다 — 공백을 걷은 뒤 센다")
  void capsMessageAt200() {
    String max = "가".repeat(200);
    assertThat(NoticeSnackbarRequestValidator.message(JSON.stringNode("  " + max + "  ")))
        .isEqualTo(max);
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.message(JSON.stringNode(max + "가")),
        "message",
        "message must be at most 200 characters");
  }

  @Test
  @DisplayName("문구는 코드 포인트로 센다 — 이모지 섞인 200자(UTF-16으로는 300)는 받고 201자는 400이다")
  void countsMessageInCodePoints() {
    String max = "설😀".repeat(100);
    assertThat(max.length()).as("UTF-16 단위로는 200을 넘는다").isEqualTo(300);
    assertThat(max.codePointCount(0, max.length())).isEqualTo(200);

    assertThat(NoticeSnackbarRequestValidator.message(JSON.stringNode(" " + max + " ")))
        .isEqualTo(max);
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.message(JSON.stringNode(max + "🎉")),
        "message",
        "message must be at most 200 characters");
  }

  @Test
  @DisplayName("주소도 코드 포인트로 센다 — 이모지 섞인 2048자는 받는다")
  void countsUrlInCodePoints() {
    String prefix = "https://forms.gle/";
    String max = prefix + "😀".repeat(2048 - prefix.length());
    assertThat(max.length()).isGreaterThan(2048);

    assertThat(NoticeSnackbarRequestValidator.url(JSON.stringNode(max))).isEqualTo(max);
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.url(JSON.stringNode(max + "a")),
        "url",
        "url must be at most 2048 characters");
  }

  @Test
  @DisplayName("문구가 비었거나 공백뿐이면 400 — field는 message다")
  void rejectsBlankMessage() {
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.message(JSON.stringNode("")),
        "message",
        "message is required");
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.message(JSON.stringNode(" \t\n　")),
        "message",
        "message is required");
  }

  @Test
  @DisplayName("문구가 없음·null·숫자·불리언이면 400 — 문자열만 받는다")
  void rejectsNonStringMessage() {
    for (JsonNode node :
        new JsonNode[] {null, JSON.nullNode(), JSON.numberNode(3), JSON.booleanNode(true)}) {
      assertInvalid(
          () -> NoticeSnackbarRequestValidator.message(node),
          "message",
          "message must be a string");
    }
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://forms.gle/abc123",
        "http://example.com",
        "HTTPS://Example.com/path?q=1#top",
        "https://docs.google.com/forms/d/e/1FAIpQ/viewform?usp=pp_url&entry.1=%EA%B0%80",
        "https://example.com:8443/설문",
      })
  @DisplayName("http·https 절대 주소는 받는다")
  void acceptsHttpUrl(String url) {
    assertThat(NoticeSnackbarRequestValidator.url(JSON.stringNode(url))).isEqualTo(url);
  }

  @Test
  @DisplayName("주소도 앞뒤 공백을 걷어 돌려준다")
  void stripsUrl() {
    assertThat(NoticeSnackbarRequestValidator.url(JSON.stringNode("  https://forms.gle/x \n")))
        .isEqualTo("https://forms.gle/x");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "forms.gle/abc",
        "/survey",
        "//forms.gle/abc",
        "ftp://example.com/file",
        "javascript:alert(1)",
        "https://",
        "https:///path",
        "https:forms.gle",
        "https://forms .gle/abc",
        "https://forms.gle/a b",
        "https://forms.gle/\u0000",
        "mailto:a@b.com",
      })
  @DisplayName("http(s) 절대 주소가 아니면 400 — 상대 경로·스킴 생략·다른 스킴·호스트 없음·공백·제어 문자")
  void rejectsNonHttpUrl(String url) {
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.url(JSON.stringNode(url)),
        "url",
        "url must be an absolute http:// or https:// address");
  }

  @Test
  @DisplayName("주소 2048자는 받고 2049자는 400이다")
  void capsUrlAt2048() {
    String prefix = "https://forms.gle/";
    String max = prefix + "a".repeat(2048 - prefix.length());
    assertThat(NoticeSnackbarRequestValidator.url(JSON.stringNode(max))).hasSize(2048);
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.url(JSON.stringNode(max + "a")),
        "url",
        "url must be at most 2048 characters");
  }

  @Test
  @DisplayName("주소가 비었거나 문자열이 아니면 400 — field는 url이다")
  void rejectsMissingUrl() {
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.url(JSON.stringNode("  ")), "url", "url is required");
    assertInvalid(() -> NoticeSnackbarRequestValidator.url(null), "url", "url must be a string");
    assertInvalid(
        () -> NoticeSnackbarRequestValidator.url(JSON.nullNode()), "url", "url must be a string");
  }

  @Test
  @DisplayName("스위치는 불리언만 받는다 — 문자열 \"true\"·숫자·null·없음은 400")
  void enabledMustBeBoolean() {
    assertThat(NoticeSnackbarRequestValidator.enabled(JSON.booleanNode(true))).isTrue();
    assertThat(NoticeSnackbarRequestValidator.enabled(JSON.booleanNode(false))).isFalse();
    for (JsonNode node :
        new JsonNode[] {null, JSON.nullNode(), JSON.stringNode("true"), JSON.numberNode(1)}) {
      assertInvalid(
          () -> NoticeSnackbarRequestValidator.enabled(node),
          "enabled",
          "enabled must be a boolean");
    }
  }

  private static void assertInvalid(ThrowingCallable call, String field, String detail) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            NoticeSnackbarException.class,
            exception -> {
              assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
              assertThat(exception.getProperties()).containsEntry("field", field);
              assertThat(exception).hasMessage(detail);
            });
  }
}
