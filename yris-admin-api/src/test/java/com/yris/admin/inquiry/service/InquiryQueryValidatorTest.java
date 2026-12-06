package com.yris.admin.inquiry.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.core.entity.InquiryStatus;
import com.yris.admin.inquiry.exception.InquiryException;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 조회·전환 파라미터의 판정 — 무엇을 거절하고 무엇을 기본값으로 흡수하는가.
 *
 * <p>슬러그가 갈리는 것이 계약이다: 조회 파라미터 위반은 {@code invalid-query}, 요청 본문 위반은 {@code invalid-request}다. 화면이 두
 * 실패를 다른 자리에 표시하므로 한쪽으로 뭉치면 안내가 엉뚱한 자리에 붙는다.
 */
class InquiryQueryValidatorTest {

  private static final Set<String> SLUGS = Set.of("partnership", "other");

  @Nested
  @DisplayName("조회 파라미터")
  class QueryParameters {

    @Test
    @DisplayName("등록되지 않은 카테고리는 invalid-query다")
    void rejectsUnknownCategory() {
      assertInvalidQuery(() -> InquiryQueryValidator.category("ghost", SLUGS));
    }

    @Test
    @DisplayName("어휘 밖 상태는 invalid-query다")
    void rejectsUnknownStatus() {
      assertInvalidQuery(() -> InquiryQueryValidator.statusFilter("typo"));
    }

    @Test
    @DisplayName("UUID 형식이 아닌 제출자 식별자는 invalid-query다")
    void rejectsMalformedSubmitterUid() {
      assertInvalidQuery(() -> InquiryQueryValidator.submitterUid("abc"));
    }

    @Test
    @DisplayName("페이지 인자가 범위를 벗어나면 invalid-query다")
    void rejectsPagingOutsideRange() {
      assertInvalidQuery(() -> InquiryQueryValidator.page("0"));
      assertInvalidQuery(() -> InquiryQueryValidator.size("201"));
      assertInvalidQuery(() -> InquiryQueryValidator.size("abc"));
    }

    @Test
    @DisplayName("빈 문자열은 미지정으로 본다")
    void treatsBlankAsAbsent() {
      assertThat(InquiryQueryValidator.category("  ", SLUGS)).isNull();
      assertThat(InquiryQueryValidator.statusFilter("")).isNull();
      assertThat(InquiryQueryValidator.submitterUid("")).isNull();
      assertThat(InquiryQueryValidator.page("")).isEqualTo(InquiryQueryValidator.FIRST_PAGE);
      assertThat(InquiryQueryValidator.size("")).isEqualTo(InquiryQueryValidator.DEFAULT_PAGE_SIZE);
    }
  }

  @Nested
  @DisplayName("전환 요청 본문")
  class RequestBody {

    @Test
    @DisplayName("어휘 밖 상태는 invalid-request다")
    void rejectsUnknownStatus() {
      assertInvalidRequest(() -> InquiryQueryValidator.requestedStatus("typo"));
      assertInvalidRequest(() -> InquiryQueryValidator.requestedStatus(null));
    }

    @Test
    @DisplayName("종결이 아닌 전환에 메모가 실리면 invalid-request다")
    void rejectsNoteOnNonClosingTransition() {
      // 조용히 버리면 어드민은 적어 둔 메모가 저장된 줄 안다.
      assertInvalidRequest(() -> InquiryQueryValidator.note("확인했습니다", InquiryStatus.IN_PROGRESS));
    }

    @Test
    @DisplayName("메모가 상한을 넘으면 invalid-request다")
    void rejectsOverlongNote() {
      assertInvalidRequest(
          () ->
              InquiryQueryValidator.note(
                  "가".repeat(InquiryQueryValidator.MAX_NOTE_LENGTH + 1), InquiryStatus.COMPLETED));
    }

    @Test
    @DisplayName("공백뿐인 메모는 없는 것으로 본다")
    void treatsBlankNoteAsAbsent() {
      assertThat(InquiryQueryValidator.note("   ", InquiryStatus.COMPLETED)).isNull();
      assertThat(InquiryQueryValidator.note(null, InquiryStatus.IN_PROGRESS)).isNull();
    }
  }

  private static void assertInvalidQuery(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(InquiryException.class)
        .extracting(thrown -> ((InquiryException) thrown).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_QUERY);
  }

  private static void assertInvalidRequest(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(InquiryException.class)
        .extracting(thrown -> ((InquiryException) thrown).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_REQUEST);
  }
}
