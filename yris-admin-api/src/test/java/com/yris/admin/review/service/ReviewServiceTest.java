package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.review.dto.interdomain.command.ConfirmQuarantineHoldCommand;
import com.yris.admin.review.dto.interdomain.command.PromoteViewsCommand;
import com.yris.admin.review.dto.interdomain.command.SelectActiveVersionCommand;
import com.yris.admin.review.dto.interdomain.query.ReviewQueueQuery;
import com.yris.admin.review.dto.interdomain.query.ViewVersionQuery;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionPayloadResult;
import com.yris.admin.review.exception.ReviewException;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 조회·조작이 <strong>읽거나 부르기 전에</strong> 거절하는 것들.
 *
 * <p>여기서 보는 것은 «어떤 예외인가»가 아니라 <strong>어떤 코드로 접히는가</strong>이고, 거절된 요청이 저장소에 닿지 않았는지도 함께 본다.
 */
class ReviewServiceTest {

  private static final String VIEW_KEY = "21:3:ko:timeline";
  private static final String ACTOR = "admin-example";

  private final ReviewQueueReader reader = mock(ReviewQueueReader.class);
  private final ReviewContractGateway gateway = mock(ReviewContractGateway.class);
  private final CommandRequestValidator validator = mock(CommandRequestValidator.class);

  private final CharacterImageUrlResolver imageUrlResolver = mock(CharacterImageUrlResolver.class);
  private final CorrectionTargetResolver correctionTargetResolver =
      mock(CorrectionTargetResolver.class);

  private final ReviewService service =
      new ReviewService(reader, gateway, validator, imageUrlResolver, correctionTargetResolver);

  @Nested
  @DisplayName("목록 조회 파라미터")
  class QueueParameters {

    /** 기본 착지 언어는 화면 몫이라 서버가 지어내지 않는다. */
    @Test
    @DisplayName("언어가 없거나 공백이면 400 invalid-query다")
    void requiresLang() {
      assertRejected(
          () -> service.queue(new ReviewQueueQuery(21, null, null, null)), ErrorCode.INVALID_QUERY);
      assertRejected(
          () -> service.queue(new ReviewQueueQuery(21, null, "  ", null)), ErrorCode.INVALID_QUERY);
      then(reader).should(never()).queue(anyLong(), any(), anyString(), anyBoolean());
    }

    @Test
    @DisplayName("경계는 생략 가능하고 양수 정수가 아니면 400 invalid-query다")
    void boundaryIsOptionalPositiveInteger() {
      service.queue(new ReviewQueueQuery(21, null, "ko", null));
      then(reader).should().queue(21, null, "ko", false);

      service.queue(new ReviewQueueQuery(21, "12", "ko", "true"));
      then(reader).should().queue(21, 12, "ko", true);

      assertRejected(
          () -> service.queue(new ReviewQueueQuery(21, "abc", "ko", null)),
          ErrorCode.INVALID_QUERY);
      assertRejected(
          () -> service.queue(new ReviewQueueQuery(21, "0", "ko", null)), ErrorCode.INVALID_QUERY);
    }

    @Test
    @DisplayName("미검수만 필터는 true/false만 받는다")
    void unreviewedOnlyAcceptsBooleanWords() {
      service.queue(new ReviewQueueQuery(21, null, "ko", "false"));
      then(reader).should().queue(21, null, "ko", false);
      assertRejected(
          () -> service.queue(new ReviewQueueQuery(21, null, "ko", "yes")),
          ErrorCode.INVALID_QUERY);
    }

    @Test
    @DisplayName("작품 식별자가 양수가 아니면 400 invalid-request다")
    void rejectsNonPositiveAnimeId() {
      assertRejected(
          () -> service.queue(new ReviewQueueQuery(0, null, "ko", null)),
          ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("뷰 키")
  class ViewKeys {

    @Test
    @DisplayName("형식 위반은 400 invalid-query다")
    void rejectsMalformedViewKey() {
      assertRejected(() -> service.detail("21:1:ko"), ErrorCode.INVALID_QUERY);
      assertRejected(() -> service.versions("21:abc:ko:timeline"), ErrorCode.INVALID_QUERY);
      assertRejected(
          () -> service.confirmQuarantineHold(new ConfirmQuarantineHoldCommand("x", ACTOR)),
          ErrorCode.INVALID_QUERY);
      then(reader).shouldHaveNoInteractions();
      then(gateway).shouldHaveNoInteractions();
    }

    /** 어휘 밖 블록 종류는 형식 위반이 아니다 — 조회는 0행이 부재로, 조작은 계약 거절이 요청 위반으로 접힌다. */
    @Test
    @DisplayName("어휘 밖 블록 종류는 파서를 통과한다")
    void unknownBlockTypePassesParser() {
      given(reader.detail(any())).willReturn(mock(ReviewViewDetailResult.class));
      service.detail("21:3:ko:foo-bar");
      then(reader).should().detail(new ViewKey(21, 3, "ko", "foo-bar"));
    }

    @Test
    @DisplayName("판 번호가 양수 정수가 아니면 400 invalid-query다")
    void rejectsMalformedVersion() {
      assertRejected(
          () -> service.version(new ViewVersionQuery(VIEW_KEY, "v3")), ErrorCode.INVALID_QUERY);
      assertRejected(
          () -> service.version(new ViewVersionQuery(VIEW_KEY, null)), ErrorCode.INVALID_QUERY);
      given(reader.version(any(), anyInt())).willReturn(new ViewVersionPayloadResult(null));
      service.version(new ViewVersionQuery(VIEW_KEY, "3"));
      then(reader).should().version(new ViewKey(21, 3, "ko", "timeline"), 3);
    }
  }

  @Nested
  @DisplayName("상태 전이 요청")
  class Promote {

    @Test
    @DisplayName("목표 상태가 이 표면의 3값 밖이면 400 invalid-request다")
    void rejectsTargetStatusOutsideSurface() {
      assertRejected(
          () ->
              service.promote(new PromoteViewsCommand(List.of(VIEW_KEY), "published", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.promote(new PromoteViewsCommand(List.of(VIEW_KEY), null, null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      then(gateway).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("빈 목록은 400 invalid-request, 원소 형식 위반은 400 invalid-query다")
    void rejectsEmptyOrMalformedKeys() {
      assertRejected(
          () -> service.promote(new PromoteViewsCommand(List.of(), "approved", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.promote(new PromoteViewsCommand(null, "approved", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.promote(new PromoteViewsCommand(List.of("21:ko"), "approved", null, ACTOR)),
          ErrorCode.INVALID_QUERY);
    }

    /** 계약이 검역 해제와 승인 취소를 원자로 묶지 않는다 — 다건은 부분 전이를 만들 수 있어 받지 않는다. */
    @Test
    @DisplayName("검역 해제·승인 취소는 한 건만 받는다")
    void singleKeyForReleaseAndDemote() {
      List<String> two = List.of(VIEW_KEY, "21:3:ko:world-memo");
      assertRejected(
          () -> service.promote(new PromoteViewsCommand(two, "validated", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.promote(new PromoteViewsCommand(two, "draft", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      then(gateway).shouldHaveNoInteractions();
    }

    /** 같은 뷰를 두 번 고른 화면이 계약의 «요청 수와 전이 수가 다르다» 거절을 받을 이유는 없다. */
    @Test
    @DisplayName("중복 키는 순서를 지키며 접고 사유는 트림해 넘긴다")
    void deduplicatesKeysAndTrimsReason() {
      service.promote(
          new PromoteViewsCommand(
              List.of(VIEW_KEY, "21:3:ko:world-memo", VIEW_KEY), "approved", "  일괄 승인 ", ACTOR));

      ArgumentCaptor<List<ViewKey>> keys = ArgumentCaptor.captor();
      then(gateway).should().promote(keys.capture(), eq("approved"), eq("일괄 승인"), eq(ACTOR));
      assertThat(keys.getValue())
          .containsExactly(
              new ViewKey(21, 3, "ko", "timeline"), new ViewKey(21, 3, "ko", "world-memo"));
    }

    @Test
    @DisplayName("사유가 상한을 넘으면 400 invalid-request다")
    void rejectsOverlongReason() {
      assertRejected(
          () ->
              service.promote(
                  new PromoteViewsCommand(List.of(VIEW_KEY), "approved", "가".repeat(1_001), ACTOR)),
          ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("대표 판 지정")
  class SelectActiveVersion {

    @Test
    @DisplayName("판 번호가 없거나 양수가 아니면 400 invalid-request다")
    void requiresPositiveVersion() {
      assertRejected(
          () -> service.selectActiveVersion(new SelectActiveVersionCommand(VIEW_KEY, null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.selectActiveVersion(new SelectActiveVersionCommand(VIEW_KEY, 0, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      then(gateway).should(never()).selectActiveVersion(any(), anyInt(), anyString());

      service.selectActiveVersion(new SelectActiveVersionCommand(VIEW_KEY, 3, ACTOR));
      then(gateway).should().selectActiveVersion(new ViewKey(21, 3, "ko", "timeline"), 3, ACTOR);
    }
  }

  private static void assertRejected(Runnable call, ErrorCode expected) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
  }
}
