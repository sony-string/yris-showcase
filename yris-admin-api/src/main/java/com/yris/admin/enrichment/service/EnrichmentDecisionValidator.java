package com.yris.admin.enrichment.service;

import com.yris.admin.enrichment.exception.EnrichmentException;

/**
 * 판정 적재·회수 본문의 관문.
 *
 * <p><strong>계약을 부르기 전에</strong> 검사한다. 계약도 사유를 요구하지 않으므로 반려의 사유 관문은 이 서버가 홀로 지는 약속이고, 뒤로 미루면 사유 없는
 * 반려가 계약에 앉는다.
 *
 * <p><strong>사유 칸은 셋이 같은 모양이지만 반려만 관문이다.</strong> 승격·회수는 비어도 막지 않고 값이 있으면 감사 사유로 그대로 넘긴다 — 승격은 「자동
 * 통과선에 못 미쳤지만 맞다」는 판단이라 후보 행 자체가 근거이고, 반려는 그 후보가 왜 틀렸는지가 후보 행에 없어 사람이 적어야 한다.
 *
 * <p>공백만인 사유는 없는 것으로 접는다 — 계약에 빈 사유가 실리면 감사 열에 「적었으나 아무 말도 없는 값」이 남는다.
 *
 * <p>길이 상한을 두지 않는다. 계약도 상한을 두지 않고 감사 전용 자유 서식이라, 서버가 상한을 발명하면 계약보다 좁은 규칙이 두 벌로 갈린다.
 */
final class EnrichmentDecisionValidator {

  private EnrichmentDecisionValidator() {}

  /** 판정값 — 필수이고 어휘 둘뿐이다. 누락과 어휘 밖은 화면이 붙일 문면이 같아 한 슬러그로 접는다. */
  static Decision decision(String raw) {
    return Decision.fromValue(raw)
        .orElseThrow(
            () ->
                EnrichmentException.invalidRequest(
                    "decision must be one of 'promote' or 'reject', but was '%s'".formatted(raw)));
  }

  /**
   * 적재 사유 — 반려만 관문이다.
   *
   * @return 앞뒤 공백을 걷은 값. 비었으면 {@code null}이고 계약에 「없음」으로 간다
   */
  static String reason(Decision decision, String raw) {
    String folded = fold(raw);
    if (decision == Decision.REJECT && folded == null) {
      throw EnrichmentException.invalidRequest(
          "reason is required when decision is 'reject', but was '%s'".formatted(raw));
    }
    return folded;
  }

  /**
   * 회수 사유 — 선택 입력이다.
   *
   * <p>회수는 「이 후보에 걸린 판정을 거둔다」는 한 가지 뜻뿐이라 사유가 없어도 무엇을 했는지가 명령 행 하나로 읽힌다.
   */
  static String cancelReason(String raw) {
    return fold(raw);
  }

  private static String fold(String raw) {
    if (raw == null) {
      return null;
    }
    String trimmed = raw.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }
}
