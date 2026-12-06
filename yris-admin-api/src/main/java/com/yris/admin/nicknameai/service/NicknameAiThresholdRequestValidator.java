package com.yris.admin.nicknameai.service;

import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiThresholdsCommand;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import java.math.BigDecimal;
import tools.jackson.databind.JsonNode;

/**
 * 기준값 변경 본문 검사 — 세 칸 모두 0 이상 1 이하, 소수 둘째 자리까지의 JSON 숫자.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다</strong>({@code NicknameReviewRequestValidator}와 같다). 검사 순서가
 * 계약이고({@code inappropriate} → {@code political} → {@code impersonation}, 처음 걸린 하나만 낸다) 여기까지는 Redis
 * 도 DB 도 보지 않는다.
 *
 * <p>문자열 {@code "0.7"}·불리언·null 은 숫자가 아니다. {@code 0.70}·{@code 1.0}처럼 끝자리 0 은 자릿수로 세지 않는다. 소수는
 * Jackson 이 배정밀도로 읽으므로 유효숫자 열일곱 자리를 넘는 꼬리는 읽기 전에 사라진다 — 그때는 사라진 뒤의 값으로 판정한다.
 */
final class NicknameAiThresholdRequestValidator {

  static final String INAPPROPRIATE = "inappropriate";
  static final String POLITICAL = "political";
  static final String IMPERSONATION = "impersonation";

  /** 소수 자릿수 상한. core-api 가 판정 행에 남기는 기준값 칸({@code NUMERIC(4, 3)})보다 좁아 그대로 실린다. */
  static final int MAX_SCALE = 2;

  private NicknameAiThresholdRequestValidator() {}

  /**
   * 본문 검사 — 통과한 값은 끝자리 0 을 지운 꼴이다({@code 0.70} → {@code 0.7}, {@code 1.00} → {@code 1}).
   *
   * @throws NicknameAiException 처음 어긴 칸의 {@code invalid-request}
   */
  static ValidatedThresholds validate(ChangeNicknameAiThresholdsCommand command) {
    BigDecimal inappropriate = threshold(command.inappropriate(), INAPPROPRIATE);
    BigDecimal political = threshold(command.political(), POLITICAL);
    BigDecimal impersonation = threshold(command.impersonation(), IMPERSONATION);
    return new ValidatedThresholds(inappropriate, political, impersonation, command.actorName());
  }

  private static BigDecimal threshold(JsonNode node, String field) {
    if (node == null || !node.isNumber()) {
      throw NicknameAiException.invalidThreshold(field);
    }
    // 1e400 처럼 배정밀도를 넘친 소수는 무한대로 읽혀 십진수로 바뀌지 않는다 — 비어 나온다.
    BigDecimal value =
        node.decimalValueOpt().orElseThrow(() -> NicknameAiException.invalidThreshold(field));
    if (!acceptable(value)) {
      throw NicknameAiException.invalidThreshold(field);
    }
    return value.stripTrailingZeros();
  }

  /** 기준값으로 받는 수인가 — 0 이상 1 이하이고 끝자리 0 을 지운 뒤 소수 둘째 자리까지. 본문 검사·Redis 칸 읽기·기본값 기동 검사가 같은 규칙을 쓴다. */
  static boolean acceptable(BigDecimal value) {
    return value.signum() >= 0
        && value.compareTo(BigDecimal.ONE) <= 0
        && value.stripTrailingZeros().scale() <= MAX_SCALE;
  }

  /** 검사를 마친 세 값과 행위자. */
  record ValidatedThresholds(
      BigDecimal inappropriate, BigDecimal political, BigDecimal impersonation, String actorName) {}
}
