package com.yris.admin.nicknameai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiAttemptLimitCommand;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import com.yris.admin.nicknameai.service.NicknameAiAttemptLimitRequestValidator.ValidatedAttemptLimit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 거절 시도 한도 본문 검사 — 범위·정수 리터럴, 검사 순서.
 *
 * <p>노드는 JSON 원문을 읽어 만든다 — 요청 본문이 거치는 것과 같은 길이어야 {@code 5.0}·{@code 1e1}이 실제처럼 실수 노드가 된다.
 */
class NicknameAiAttemptLimitRequestValidatorTest {

  private static final ObjectMapper JSON = JsonMapper.builder().build();
  private static final String MAX_REJECTIONS_DETAIL =
      "maxRejections must be an integer from 1 to 100";
  private static final String WINDOW_MINUTES_DETAIL =
      "windowMinutes must be an integer from 1 to 1440";

  @ParameterizedTest(name = "{0}·{1}")
  @CsvSource({"1, 1", "100, 1440", "5, 30", "10, 60"})
  @DisplayName("케이스 12 — 경계 {1, 1}·{100, 1440}을 포함해 범위 안의 정수면 통과한다")
  void acceptsBoundaries(int maxRejections, int windowMinutes) {
    ValidatedAttemptLimit validated =
        validate(Integer.toString(maxRejections), Integer.toString(windowMinutes));

    assertThat(validated)
        .isEqualTo(new ValidatedAttemptLimit(maxRejections, windowMinutes, "admin-example"));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "0",
        "101",
        "-1",
        "5.0",
        "1e1",
        "1E1",
        "\"5\"",
        "null",
        "true",
        "[5]",
        "{\"value\":5}",
        "99999999999",
        "99999999999999999999999"
      })
  @DisplayName("maxRejections 가 1~100 정수 리터럴이 아니면 400 invalid-request, detail 은 그 칸")
  void rejectsInvalidMaxRejections(String raw) {
    assertThatThrownBy(() -> validate(raw, "60"))
        .isInstanceOf(NicknameAiException.class)
        .satisfies(
            exception ->
                assertThat(((YrisException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_REQUEST))
        .hasMessage(MAX_REJECTIONS_DETAIL);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"0", "1441", "60.0", "6e1", "\"60\"", "null", "false"})
  @DisplayName("windowMinutes 가 1~1440 정수 리터럴이 아니면 400 invalid-request, detail 은 그 칸")
  void rejectsInvalidWindowMinutes(String raw) {
    assertThatThrownBy(() -> validate("10", raw)).hasMessage(WINDOW_MINUTES_DETAIL);
  }

  @Test
  @DisplayName("칸이 없으면 400 — 빈 본문은 첫 칸 maxRejections 로, windowMinutes 만 없으면 그 칸으로 걸린다")
  void rejectsMissingFields() {
    assertThatThrownBy(
            () ->
                NicknameAiAttemptLimitRequestValidator.validate(
                    new ChangeNicknameAiAttemptLimitCommand(null, null, "admin-example")))
        .hasMessage(MAX_REJECTIONS_DETAIL);
    assertThatThrownBy(
            () ->
                NicknameAiAttemptLimitRequestValidator.validate(
                    new ChangeNicknameAiAttemptLimitCommand(JSON.readTree("5"), null, "admin-example")))
        .hasMessage(WINDOW_MINUTES_DETAIL);
  }

  @Test
  @DisplayName("케이스 14 — 두 칸 다 위반이면 maxRejections 하나만 낸다")
  void reportsFirstViolationInOrder() {
    assertThatThrownBy(() -> validate("0", "0")).hasMessage(MAX_REJECTIONS_DETAIL);
    assertThatThrownBy(() -> validate("5.0", "\"60\"")).hasMessage(MAX_REJECTIONS_DETAIL);
  }

  private static ValidatedAttemptLimit validate(String maxRejections, String windowMinutes) {
    JsonNode body =
        JSON.readTree(
            "{\"maxRejections\":%s,\"windowMinutes\":%s}".formatted(maxRejections, windowMinutes));
    return NicknameAiAttemptLimitRequestValidator.validate(
        new ChangeNicknameAiAttemptLimitCommand(
            body.get("maxRejections"), body.get("windowMinutes"), "admin-example"));
  }
}
