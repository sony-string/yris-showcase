package com.yris.admin.nicknameai.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.common.exception.YrisException;
import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiThresholdsCommand;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import com.yris.admin.nicknameai.service.NicknameAiThresholdRequestValidator.ValidatedThresholds;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기준값 본문 검사 — 범위·자릿수·타입, 검사 순서, 통과한 값의 꼴.
 *
 * <p>노드는 JSON 원문을 읽어 만든다 — 요청 본문이 거치는 것과 같은 길(소수는 배정밀도 노드)이어야 자릿수 판정이 실제와 같다.
 */
class NicknameAiThresholdRequestValidatorTest {

  private static final ObjectMapper JSON = JsonMapper.builder().build();
  private static final String VALID = "0.7";

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    "0, 0",
    "1, 1",
    "0.65, 0.65",
    "0.7, 0.7",
    "0.70, 0.7",
    "1.00, 1",
    "1.0, 1",
    "0.0, 0",
    "0.05, 0.05",
    "1E-1, 0.1",
    "-0.0, 0"
  })
  @DisplayName("케이스 7 — 0 이상 1 이하·소수 둘째 자리까지면 통과하고, 끝자리 0 을 지운 꼴로 돌려준다")
  void acceptsValidThresholds(String raw, String expected) {
    ValidatedThresholds validated = validate(raw, VALID, VALID);

    assertThat(validated.inappropriate()).isEqualByComparingTo(expected);
    assertThat(validated.inappropriate().toPlainString()).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "-0.01",
        "1.01",
        "2",
        "0.655",
        "0.001",
        "0.30000000000000004",
        "1e400",
        "\"0.7\"",
        "true",
        "null",
        "[0.7]",
        "{\"value\":0.7}"
      })
  @DisplayName("범위 밖·셋째 자리 이상·숫자 아님은 400 invalid-request 이고 detail 은 칸 이름만 말한다")
  void rejectsInvalidThresholds(String raw) {
    assertThatThrownBy(() -> validate(VALID, raw, VALID))
        .isInstanceOf(NicknameAiException.class)
        .satisfies(
            exception ->
                assertThat(((YrisException) exception).getErrorCode())
                    .isEqualTo(ErrorCode.INVALID_REQUEST))
        .hasMessage("political must be a number from 0 to 1 with at most 2 decimal places");
  }

  @Test
  @DisplayName("칸이 없으면 400 — 빈 본문 {} 은 첫 칸 inappropriate 로 걸린다")
  void rejectsMissingFields() {
    assertThatThrownBy(
            () ->
                NicknameAiThresholdRequestValidator.validate(
                    new ChangeNicknameAiThresholdsCommand(null, null, null, "admin-example")))
        .hasMessageStartingWith("inappropriate ");
  }

  @Test
  @DisplayName("케이스 6 — 검사 순서 inappropriate → political → impersonation, 처음 걸린 하나만 낸다")
  void reportsFirstViolationInOrder() {
    assertThatThrownBy(() -> validate("2", "2", "2")).hasMessageStartingWith("inappropriate ");
    assertThatThrownBy(() -> validate(VALID, "2", "2")).hasMessageStartingWith("political ");
    assertThatThrownBy(() -> validate(VALID, VALID, "2")).hasMessageStartingWith("impersonation ");
  }

  @Test
  @DisplayName("세 칸과 행위자를 그대로 옮긴다")
  void carriesAllValuesAndActor() {
    ValidatedThresholds validated = validate("0.65", "0.7", "0.8");

    assertThat(validated)
        .isEqualTo(
            new ValidatedThresholds(
                new BigDecimal("0.65"), new BigDecimal("0.7"), new BigDecimal("0.8"), "admin-example"));
  }

  private static ValidatedThresholds validate(
      String inappropriate, String political, String impersonation) {
    JsonNode body =
        JSON.readTree(
            "{\"inappropriate\":%s,\"political\":%s,\"impersonation\":%s}"
                .formatted(inappropriate, political, impersonation));
    return NicknameAiThresholdRequestValidator.validate(
        new ChangeNicknameAiThresholdsCommand(
            body.get("inappropriate"),
            body.get("political"),
            body.get("impersonation"),
            "admin-example"));
  }
}
