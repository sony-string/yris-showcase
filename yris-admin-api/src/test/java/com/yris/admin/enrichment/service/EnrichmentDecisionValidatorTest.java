package com.yris.admin.enrichment.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.enrichment.exception.EnrichmentException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 판정값과 사유의 관문(SPEC §3·§4 케이스 24·26).
 *
 * <p>사유 칸은 승격·반려·회수가 같은 모양이지만 <strong>반려만 관문</strong>이라, 그 비대칭이 여기서 문자 단위로 고정된다. 통합 테스트는 관문이 계약 호출을
 * 실제로 막는가를 보고, 여기서는 어떤 값이 「없음」으로 접히는가를 본다.
 */
class EnrichmentDecisionValidatorTest {

  /** 판정값 어휘는 둘뿐이고, 이 값이 그대로 응답의 판정 축 어휘가 된다. */
  @Test
  @DisplayName("promote·reject만 통과하고 계약 슬러그로 옮겨진다")
  void acceptsOnlyTheTwoDecisionValues() {
    assertThat(EnrichmentDecisionValidator.decision("promote")).isEqualTo(Decision.PROMOTE);
    assertThat(EnrichmentDecisionValidator.decision("reject")).isEqualTo(Decision.REJECT);
    assertThat(Decision.PROMOTE.commandType()).isEqualTo("enrich_promote");
    assertThat(Decision.REJECT.commandType()).isEqualTo("enrich_reject");
  }

  /** 케이스 26 — 어휘 밖 값과 누락은 화면이 붙일 문면이 같아 한 슬러그로 접힌다. */
  @Test
  @DisplayName("어휘 밖 판정값과 누락은 invalid-request")
  void rejectsUnknownDecisionValue() {
    for (String raw : List.of("approve", "PROMOTE", "")) {
      assertThatThrownBy(() -> EnrichmentDecisionValidator.decision(raw))
          .as(raw)
          .isInstanceOf(EnrichmentException.class)
          .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
    }
    assertThatThrownBy(() -> EnrichmentDecisionValidator.decision(null))
        .isInstanceOf(EnrichmentException.class);
  }

  /** 케이스 24 — 반려의 사유 관문. 공백뿐인 값은 없는 것으로 접혀 같은 거절을 받는다. */
  @Test
  @DisplayName("반려는 사유가 비면 invalid-request")
  void requiresReasonForReject() {
    for (String raw : List.of("", "   ", "\n\t")) {
      assertThatThrownBy(() -> EnrichmentDecisionValidator.reason(Decision.REJECT, raw))
          .as("'%s'", raw)
          .isInstanceOf(EnrichmentException.class)
          .extracting(exception -> ((EnrichmentException) exception).getErrorCode())
          .isEqualTo(ErrorCode.INVALID_REQUEST);
    }
    assertThatThrownBy(() -> EnrichmentDecisionValidator.reason(Decision.REJECT, null))
        .isInstanceOf(EnrichmentException.class);

    assertThat(EnrichmentDecisionValidator.reason(Decision.REJECT, "  근거가 어긋난다 "))
        .isEqualTo("근거가 어긋난다");
  }

  /** 승격은 사유가 선택이고, 실린 값은 감사 사유로 그대로 넘어간다. */
  @Test
  @DisplayName("승격은 사유가 비어도 통과하고 공백만인 값은 없음으로 접힌다")
  void allowsEmptyReasonForPromote() {
    assertThat(EnrichmentDecisionValidator.reason(Decision.PROMOTE, null)).isNull();
    assertThat(EnrichmentDecisionValidator.reason(Decision.PROMOTE, "   ")).isNull();
    assertThat(EnrichmentDecisionValidator.reason(Decision.PROMOTE, " 맞는 사실 ")).isEqualTo("맞는 사실");
  }

  /** 회수 사유는 승격과 같은 규칙이다 — 관문이 없고 공백만인 값은 계약에 실리지 않는다. */
  @Test
  @DisplayName("회수 사유는 선택이고 공백만인 값은 없음으로 접힌다")
  void foldsBlankCancelReason() {
    assertThat(EnrichmentDecisionValidator.cancelReason(null)).isNull();
    assertThat(EnrichmentDecisionValidator.cancelReason("  ")).isNull();
    assertThat(EnrichmentDecisionValidator.cancelReason(" 잘못 눌렀다 ")).isEqualTo("잘못 눌렀다");
  }

  /** 판정 축의 값 어휘가 요청의 판정값과 같아야 화면이 둘을 매핑하지 않는다. */
  @Test
  @DisplayName("판정 축은 명령 유형을 요청 어휘로 되옮기고 모르는 유형은 none이다")
  void mapsCommandTypeBackToRequestVocabulary() {
    assertThat(Decision.axisOf("enrich_promote")).isEqualTo("promote");
    assertThat(Decision.axisOf("enrich_reject")).isEqualTo("reject");
    assertThat(Decision.axisOf("glossary_correct")).isEqualTo(Decision.NONE);
    assertThat(Decision.NONE).isEqualTo("none");
  }
}
