package com.yris.admin.nicknameai.service;

import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MAX_MAX_REJECTIONS;
import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MAX_WINDOW_MINUTES;
import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MIN_MAX_REJECTIONS;
import static com.yris.admin.nicknameai.service.NicknameAiAttemptLimitStore.MIN_WINDOW_MINUTES;

import com.yris.admin.nicknameai.dto.interdomain.command.ChangeNicknameAiAttemptLimitCommand;
import com.yris.admin.nicknameai.exception.NicknameAiException;
import java.math.BigInteger;
import tools.jackson.databind.JsonNode;

/**
 * 거절 시도 한도 변경 본문 검사 — {@code maxRejections} 1~100, {@code windowMinutes} 1~1440 의 JSON 정수 리터럴.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다</strong>({@link NicknameAiThresholdRequestValidator}와 같다). 검사 순서가
 * 계약이고({@code maxRejections} → {@code windowMinutes}, 처음 걸린 하나만 낸다) 여기까지는 Redis 도 DB 도 보지 않는다.
 *
 * <p>소수점·지수 표기({@code 5.0}·{@code 1e1})는 값이 정수여도 정수 리터럴이 아니다 — 파서가 실수 토큰으로 읽어 정수 노드가 되지 않는다. 문자열
 * {@code "5"}·불리언·null·칸 없음도 위반이다. 아주 큰 정수도 정수 노드라 범위 검사에서 걸린다.
 */
final class NicknameAiAttemptLimitRequestValidator {

  static final String MAX_REJECTIONS = NicknameAiAttemptLimitStore.FIELD_MAX_REJECTIONS;
  static final String WINDOW_MINUTES = NicknameAiAttemptLimitStore.FIELD_WINDOW_MINUTES;

  private NicknameAiAttemptLimitRequestValidator() {}

  /**
   * 본문 검사.
   *
   * @throws NicknameAiException 처음 어긴 칸의 {@code invalid-request}
   */
  static ValidatedAttemptLimit validate(ChangeNicknameAiAttemptLimitCommand command) {
    int maxRejections =
        integer(command.maxRejections(), MAX_REJECTIONS, MIN_MAX_REJECTIONS, MAX_MAX_REJECTIONS);
    int windowMinutes =
        integer(command.windowMinutes(), WINDOW_MINUTES, MIN_WINDOW_MINUTES, MAX_WINDOW_MINUTES);
    return new ValidatedAttemptLimit(maxRejections, windowMinutes, command.actorName());
  }

  private static int integer(JsonNode node, String field, int min, int max) {
    if (node == null || !node.isIntegralNumber()) {
      throw NicknameAiException.invalidAttemptLimit(field, min, max);
    }
    BigInteger value = node.bigIntegerValue();
    if (value.compareTo(BigInteger.valueOf(min)) < 0
        || value.compareTo(BigInteger.valueOf(max)) > 0) {
      throw NicknameAiException.invalidAttemptLimit(field, min, max);
    }
    return value.intValueExact();
  }

  /** 검사를 마친 두 값과 행위자. */
  record ValidatedAttemptLimit(int maxRejections, int windowMinutes, String actorName) {}
}
