package com.yris.admin.overview.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.overview.dto.interdomain.command.CancelJobCommand;
import com.yris.admin.overview.dto.interdomain.command.CancelReviewCommand;
import com.yris.admin.overview.dto.interdomain.query.PendingCommandQuery;
import com.yris.admin.overview.exception.AnimeOverviewException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 조회·조작이 <strong>읽거나 부르기 전에</strong> 거절하는 것들.
 *
 * <p>검증을 서비스가 지는 이유는 슬러그다 — 형식 위반을 프레임워크에 맡기면 응답의 오류 종류가 카탈로그 밖 값으로 덮여 화면이 사유를 고를 수 없다. 그래서 여기서 보는
 * 것은 «어떤 예외인가»가 아니라 <strong>어떤 코드로 접히는가</strong>이고, 거절된 요청이 저장소에 닿지 않았는지도 함께 본다.
 */
class AnimeOverviewServiceTest {

  private static final String JOB_ID = "1b4e28ba-2fa1-11d2-883f-0016d3cca427";
  private static final String COMMAND_ID = "6fa459ea-ee8a-3ca4-894e-db77e160355e";
  private static final String ACTOR = "admin-example";

  private final AnimeOverviewReader animeOverviewReader = mock(AnimeOverviewReader.class);
  private final PendingCommandReader pendingCommandReader = mock(PendingCommandReader.class);
  private final CancelContractGateway cancelContractGateway = mock(CancelContractGateway.class);

  private final AnimeOverviewService service =
      new AnimeOverviewService(animeOverviewReader, pendingCommandReader, cancelContractGateway);

  @Nested
  @DisplayName("경로 식별자")
  class PathIdentifiers {

    /** «없는 작품»으로 접으면 화면이 목록을 다시 받아도 원인(호출 조립)이 고쳐지지 않는다. */
    @Test
    @DisplayName("작품 식별자가 양수가 아니면 400 invalid-request다")
    void rejectsNonPositiveAnimeId() {
      assertRejected(() -> service.progress(0), ErrorCode.INVALID_REQUEST);
      assertRejected(() -> service.registration(-1), ErrorCode.INVALID_REQUEST);
      assertRejected(() -> service.blockingSignals(0), ErrorCode.INVALID_REQUEST);
      assertRejected(() -> service.jobs(0), ErrorCode.INVALID_REQUEST);

      then(animeOverviewReader).should(never()).progress(anyLong());
    }

    @Test
    @DisplayName("잡·명령 식별자가 UUID 형식이 아니면 400 invalid-request다")
    void rejectsMalformedIdentifiers() {
      assertRejected(
          () -> service.cancelJob(new CancelJobCommand("abc", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.cancelReviewCommand(new CancelReviewCommand("abc", "회수", ACTOR)),
          ErrorCode.INVALID_REQUEST);

      then(cancelContractGateway).shouldHaveNoInteractions();
    }

    /**
     * 축약 표기를 받아 주지 않는다.
     *
     * <p>표준 파서는 «1-1-1-1-1»을 정상 값으로 읽는다 — 그 값이 조회를 타고 들어가면 «없는 대상»으로 돌아오고, 원인이 조립 실수인데 화면은 목록이 낡았다고
     * 안내하게 된다.
     */
    @Test
    @DisplayName("축약 UUID 표기도 형식 위반이다")
    void rejectsAbbreviatedUuid() {
      assertRejected(
          () -> service.cancelJob(new CancelJobCommand("1-1-1-1-1", null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
    }
  }

  @Nested
  @DisplayName("취소 사유")
  class CancelReason {

    /** 잡 취소는 급한 중단이라 사유를 강요하지 않는다. */
    @Test
    @DisplayName("잡 취소의 사유는 선택이다")
    void jobReasonIsOptional() {
      assertThatCode(() -> service.cancelJob(new CancelJobCommand(JOB_ID, null, ACTOR)))
          .doesNotThrowAnyException();
      assertThatCode(() -> service.cancelJob(new CancelJobCommand(JOB_ID, "  ", ACTOR)))
          .doesNotThrowAnyException();
    }

    /** 명령 취소는 검수 판정을 되돌리는 조작이라 이유가 기록에 남아야 한다 — 공백으로 우회하는 길을 남기지 않는다. */
    @Test
    @DisplayName("명령 취소의 사유는 필수다")
    void commandReasonIsRequired() {
      assertRejected(
          () -> service.cancelReviewCommand(new CancelReviewCommand(COMMAND_ID, null, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.cancelReviewCommand(new CancelReviewCommand(COMMAND_ID, "   ", ACTOR)),
          ErrorCode.INVALID_REQUEST);

      then(cancelContractGateway).shouldHaveNoInteractions();
    }

    /** 상한은 트림 뒤 길이로 본다 — 앞뒤 공백이 상한을 넘기는 요인이 되면 같은 사유가 붙였다 뗐다에 따라 갈린다. */
    @Test
    @DisplayName("사유가 상한을 넘으면 400 invalid-request다")
    void rejectsOverlongReason() {
      String overlong = "가".repeat(1_001);

      assertRejected(
          () -> service.cancelJob(new CancelJobCommand(JOB_ID, overlong, ACTOR)),
          ErrorCode.INVALID_REQUEST);
      assertRejected(
          () -> service.cancelReviewCommand(new CancelReviewCommand(COMMAND_ID, overlong, ACTOR)),
          ErrorCode.INVALID_REQUEST);

      assertThatCode(
              () ->
                  service.cancelReviewCommand(
                      new CancelReviewCommand(COMMAND_ID, "가".repeat(1_000), ACTOR)))
          .as("경계값은 통과한다")
          .doesNotThrowAnyException();
    }
  }

  @Nested
  @DisplayName("대상 뷰 좁히기")
  class ViewKeyNarrowing {

    /** 형식 위반을 빈 목록으로 돌려주면 «그 뷰에 명령이 없다»로 오독된다. */
    @Test
    @DisplayName("형태가 어긋난 값은 400 invalid-query다")
    void rejectsMalformedViewKey() {
      assertRejected(
          () -> service.pendingCommands(new PendingCommandQuery(21, "21:ko")),
          ErrorCode.INVALID_QUERY);

      then(pendingCommandReader).should(never()).pendingCommands(anyLong(), any());
    }

    /** 생략은 위반이 아니라 «좁히지 않음»이다. */
    @Test
    @DisplayName("생략하면 좁히지 않고 그대로 읽는다")
    void treatsAbsentViewKeyAsNoNarrowing() {
      service.pendingCommands(new PendingCommandQuery(21, null));
      service.pendingCommands(new PendingCommandQuery(21, "  "));

      then(pendingCommandReader).should(org.mockito.Mockito.times(2)).pendingCommands(21, null);
    }
  }

  private static void assertRejected(Runnable call, ErrorCode expected) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            AnimeOverviewException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(expected));
  }
}
