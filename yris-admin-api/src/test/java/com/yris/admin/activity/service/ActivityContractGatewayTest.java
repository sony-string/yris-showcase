package com.yris.admin.activity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import com.yris.admin.activity.exception.ActivityException;
import com.yris.admin.activity.service.ActivityContractGateway.CommandPage;
import com.yris.admin.activity.service.ActivityContractGateway.Criteria;
import com.yris.admin.activity.service.ActivityContractGateway.TransitionCriteria;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.CommandActivityRow;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.CommandSummaryRow;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewTransitionViewRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 계약 창구의 두 약속 — 선택 축을 {@code NULL} 없이 접는 규칙과, 장애를 {@code upstream-unavailable}로 가르는 규칙.
 *
 * <p>접기 규칙은 SQL과 한 몸이라 통합 테스트가 결과로 확인하지만, «어떤 값으로 접혔는가»는 여기서 문자 단위로 고정한다 — 와일드카드 이스케이프가 빠지면 통합 테스트는
 * 그 검색어를 쓰지 않는 한 초록이다.
 *
 * <p>장애 갈래는 실제 DB로 만들기 어렵다. 트랜잭션을 여는 자리의 실패까지 잡히는지가 이 클래스가 애노테이션 대신 템플릿을 쓴 이유이므로, 그 경로를 목으로 세운다.
 */
class ActivityContractGatewayTest {

  private static final Criteria UNFILTERED = new Criteria(21L, null, null, null, null);

  private final OnboardingRegistrationViewRepository registrations =
      mock(OnboardingRegistrationViewRepository.class);
  private final AdminActivityViewRepository activities = mock(AdminActivityViewRepository.class);
  private final ViewTransitionViewRepository transitions = mock(ViewTransitionViewRepository.class);
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);
  private final ActivityContractGateway gateway =
      new ActivityContractGateway(registrations, activities, transitions, transactionManager);

  @BeforeEach
  void openTransactions() {
    given(transactionManager.getTransaction(any())).willReturn(new SimpleTransactionStatus());
    given(registrations.existsById(21L)).willReturn(true);
    // 요약 목을 먼저 세운다 — given() 안에서 다른 목을 스텁하면 미완성 스텁으로 터진다.
    CommandSummaryRow summaryRow = summary(47, 3, 2);
    given(activities.findCommandSummary(21L)).willReturn(summaryRow);
    given(
            activities.findCommandPage(
                anyLong(), anyString(), anyString(), any(Instant.class), any(Instant.class), any()))
        .willReturn(Page.empty());
    given(
            transitions.findTransitionPage(
                anyLong(),
                anyString(),
                anyString(),
                anyString(),
                any(Instant.class),
                any(Instant.class),
                any()))
        .willReturn(Page.empty());
    given(transitions.countTransitions(21L)).willReturn(312L);
  }

  @Nested
  @DisplayName("전이 축 접기")
  class TransitionFolding {

    private static final TransitionCriteria NONE =
        new TransitionCriteria(21L, null, null, null, null);

    @Test
    @DisplayName("아무 축도 없으면 행위자 종류·원인은 빈 문자열, 이름은 전부 매치, 기간은 열린 경계다")
    void foldsAbsentAxes() {
      ActivityContractGateway.TransitionPage page = gateway.findTransitionPage(NONE, 1, 20);

      then(transitions)
          .should()
          .findTransitionPage(
              eq(21L),
              eq(""),
              eq(""),
              eq("%"),
              eq(Instant.EPOCH),
              eq(Instant.parse("9999-12-31T00:00:00Z")),
              eq(PageRequest.of(0, 20)));
      assertThat(page.totalCount()).as("요약은 필터 무관 전체 건수다").isEqualTo(312L);
    }

    /** 갈래마다 한 축만 선다 — 「사람 판정만」은 행위자 종류, 「게시」는 원인. 이름 검색은 소문자 부분일치 패턴이다. */
    @Test
    @DisplayName("사람 갈래는 행위자 종류로, 게시 갈래는 원인으로 넘기고 이름은 패턴으로 접는다")
    void foldsPresentAxes() {
      Instant from = Instant.parse("2026-08-01T00:00:00Z");
      Instant to = Instant.parse("2026-08-06T00:00:00Z");

      gateway.findTransitionPage(
          new TransitionCriteria(21L, TransitionGroup.HUMAN, "영표", from, to), 2, 20);
      gateway.findTransitionPage(
          new TransitionCriteria(21L, TransitionGroup.PUBLISH, null, null, null), 1, 20);

      then(transitions)
          .should()
          .findTransitionPage(
              eq(21L),
              eq("human"),
              eq(""),
              eq("%영표%"),
              eq(from),
              eq(to),
              eq(PageRequest.of(1, 20)));
      then(transitions)
          .should()
          .findTransitionPage(
              eq(21L),
              eq(""),
              eq("publish"),
              eq("%"),
              eq(Instant.EPOCH),
              eq(Instant.parse("9999-12-31T00:00:00Z")),
              eq(PageRequest.of(0, 20)));
    }

    /** 케이스 9 — 부재는 전이 페이지를 읽기 전에 갈라 낸다. */
    @Test
    @DisplayName("등록 표면에 없는 작품은 not-found이고 전이를 읽지 않는다")
    void rejectsUnregisteredAnime() {
      given(registrations.existsById(21L)).willReturn(false);

      assertThatThrownBy(() -> gateway.findTransitionPage(NONE, 1, 20))
          .isInstanceOf(ActivityException.class)
          .extracting(exception -> ((ActivityException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      then(transitions).shouldHaveNoInteractions();
    }
  }

  @Nested
  @DisplayName("선택 축 접기")
  class Folding {

    @Test
    @DisplayName("아무 축도 없으면 갈래는 빈 문자열, 적재자는 전부 매치, 기간은 열린 경계다")
    void foldsAbsentAxes() {
      gateway.findCommandPage(UNFILTERED, 1, 20);

      then(activities)
          .should()
          .findCommandPage(
              eq(21L),
              eq(""),
              eq("%"),
              eq(Instant.EPOCH),
              eq(Instant.parse("9999-12-31T00:00:00Z")),
              eq(PageRequest.of(0, 20)));
    }

    @Test
    @DisplayName("갈래는 쉼표로 이은 유형 목록으로, 적재자는 소문자 부분일치 패턴으로 넘긴다")
    void foldsPresentAxes() {
      Instant from = Instant.parse("2026-08-01T00:00:00Z");
      Instant to = Instant.parse("2026-08-06T00:00:00Z");

      gateway.findCommandPage(
          new Criteria(21L, CommandGroup.BLOCK_FEEDBACK, "Kim_50%", from, to), 3, 20);

      ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
      then(activities)
          .should()
          .findCommandPage(
              eq(21L),
              eq("block_regen,delta_correct,retranslate"),
              eq("%kim\\_50\\%%"),
              eq(from),
              eq(to),
              pageable.capture());
      // 계약은 1부터, 데이터 접근 계층은 0부터 센다 — 변환이 한 칸 밀리면 2페이지가 두 번 나온다.
      assertThat(pageable.getValue().getPageNumber()).isEqualTo(2);
      assertThat(pageable.getValue().getPageSize()).isEqualTo(20);
      assertThat(pageable.getValue().getSort().isUnsorted())
          .as("정렬은 SQL이 고정한다 — 페이지 요청에 실으면 두 정렬이 겹친다")
          .isTrue();
    }

    @Test
    @DisplayName("페이지 행·필터 건수·요약 셋이 한 값으로 묶여 나온다")
    void assemblesPage() {
      CommandActivityRow row = mock(CommandActivityRow.class);
      given(
              activities.findCommandPage(
                  anyLong(),
                  anyString(),
                  anyString(),
                  any(Instant.class),
                  any(Instant.class),
                  any()))
          // 창 크기를 1로 둔다 — PageImpl은 첫 페이지가 덜 찼으면 전체 건수를 내용 수로 접는다.
          .willReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 1), 6));

      CommandPage page = gateway.findCommandPage(UNFILTERED, 1, 20);

      assertThat(page.rows()).containsExactly(row);
      assertThat(page.filteredCount()).isEqualTo(6);
      assertThat(page.totalCount()).isEqualTo(47);
      assertThat(page.openCount()).isEqualTo(3);
      assertThat(page.canceledCount()).isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("거절과 장애")
  class Failures {

    /** 케이스 14 — 부재는 페이지를 읽기 전에 갈라 낸다. */
    @Test
    @DisplayName("등록 표면에 없는 작품은 not-found이고 페이지를 읽지 않는다")
    void rejectsUnregisteredAnime() {
      given(registrations.existsById(21L)).willReturn(false);

      assertThatThrownBy(() -> gateway.findCommandPage(UNFILTERED, 1, 20))
          .isInstanceOf(ActivityException.class)
          .extracting(exception -> ((ActivityException) exception).getErrorCode())
          .isEqualTo(ErrorCode.NOT_FOUND);
      then(activities).shouldHaveNoInteractions();
    }

    /** 케이스 16 — 조회 도중의 연결 실패. */
    @Test
    @DisplayName("조회가 장애로 실패하면 upstream-unavailable이다")
    void mapsDataAccessFailure() {
      given(registrations.existsById(21L))
          .willThrow(new DataAccessResourceFailureException("connection refused"));

      assertThatThrownBy(() -> gateway.findCommandPage(UNFILTERED, 1, 20))
          .isInstanceOf(ActivityException.class)
          .extracting(exception -> ((ActivityException) exception).getErrorCode())
          .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
    }

    /** 케이스 16 — 트랜잭션을 여는 자리의 실패. 애노테이션 경계였다면 이 실패는 메서드 안의 catch에 닿지 않는다. */
    @Test
    @DisplayName("트랜잭션을 열지 못해도 upstream-unavailable이다")
    void mapsTransactionOpenFailure() {
      given(transactionManager.getTransaction(any()))
          .willThrow(new CannotCreateTransactionException("could not open connection"));

      assertThatThrownBy(() -> gateway.findCommandPage(UNFILTERED, 1, 20))
          .isInstanceOf(ActivityException.class)
          .extracting(exception -> ((ActivityException) exception).getErrorCode())
          .isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
    }
  }

  private static CommandSummaryRow summary(long total, long open, long canceled) {
    CommandSummaryRow row = mock(CommandSummaryRow.class);
    given(row.getTotalCount()).willReturn(total);
    given(row.getOpenCount()).willReturn(open);
    given(row.getCanceledCount()).willReturn(canceled);
    return row;
  }
}
