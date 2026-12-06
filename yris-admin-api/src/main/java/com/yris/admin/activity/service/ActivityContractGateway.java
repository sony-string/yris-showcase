package com.yris.admin.activity.service;

import com.yris.admin.activity.exception.ActivityException;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.CommandActivityRow;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.CommandSummaryRow;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewTransitionViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewTransitionViewRepository.TransitionRow;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 활동 기록 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong> — 읽기 전용이고 함수 호출이 없다(PRD NFR-1).
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}과 {@code crossdb/guidegen/}의 SQL
 * 상수에 산다. 이 클래스가 아는 것은 그 상수와 저장소 메서드의 이름뿐이다.
 *
 * <p><strong>조회 넷(작품 존재 · 페이지 · 건수 · 요약)이 읽기 전용 트랜잭션 하나 안에서 돈다.</strong> 따로 열면 그 사이의 변동이 «47건이라면서
 * 3페이지가 비었다»로 새어 나오고, 화면은 그것을 자기 버그로 읽는다. 경계를 애노테이션이 아니라 {@link TransactionTemplate}으로 여는 것은
 * <strong>연결 실패를 이 클래스가 잡기 위해서</strong>다 — 프록시가 트랜잭션을 여는 자리에서 난 실패는 메서드 안의 {@code catch}에 닿지 않는다.
 *
 * <p>계약 장애(연결·타임아웃)는 전부 {@code upstream-unavailable}로 접는다. 읽기뿐이라 «규칙이 갈렸다» 갈래가 없다 — 재시도가 곧 복구다.
 */
@Service
public class ActivityContractGateway {

  /** {@code LIKE}에서 뜻을 갖는 문자 — 리터럴로 만들려면 이스케이프 문자를 앞에 붙여야 한다. */
  private static final String LIKE_ESCAPE = "\\";

  /** 갈래를 걸지 않을 때의 값. SQL이 이 값을 «조건 꺼짐»으로 읽는다. */
  private static final String NO_COMMAND_TYPES = "";

  private static final String NO_CAUSE = "";

  /** 적재자를 걸지 않을 때의 패턴 — 적재자 열이 {@code NOT NULL}이라 전부 매치한다. */
  private static final String ANY_ACTOR = "%";

  /**
   * 기간 하한을 두지 않을 때의 값. 계약 이력은 도입 시점(2026) 이후뿐이라 이보다 이른 적재는 없다.
   *
   * <p>경계값으로 «조건 꺼짐»을 표현하는 이유는 {@code NULL} 바인딩 때문이다 — {@code
   * ContractViewSql#ACTIVITY_COMMAND_FILTER} 참조.
   */
  private static final Instant NO_LOWER_BOUND = Instant.EPOCH;

  /** 기간 상한을 두지 않을 때의 값 — PostgreSQL {@code timestamptz}가 받는 범위 안의 먼 미래다. */
  private static final Instant NO_UPPER_BOUND = Instant.parse("9999-12-31T00:00:00Z");

  private final OnboardingRegistrationViewRepository registrationViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final ViewTransitionViewRepository viewTransitionViewRepository;
  private final TransactionTemplate readOnlyTransaction;

  public ActivityContractGateway(
      OnboardingRegistrationViewRepository registrationViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      ViewTransitionViewRepository viewTransitionViewRepository,
      @Qualifier("guideGenTransactionManager")
          PlatformTransactionManager guideGenTransactionManager) {
    this.registrationViewRepository = registrationViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.viewTransitionViewRepository = viewTransitionViewRepository;
    this.readOnlyTransaction = new TransactionTemplate(guideGenTransactionManager);
    this.readOnlyTransaction.setReadOnly(true);
  }

  /**
   * 명령 기록 한 페이지와 작품 전체 요약.
   *
   * @param criteria 검증을 마친 조회 조건
   * @param page 1부터 세는 페이지 번호
   * @param size 한 페이지에 담을 행 수
   * @throws ActivityException 그 작품이 등록 표면에 없으면 {@code not-found}, 계약 장애면 {@code
   *     upstream-unavailable}
   */
  public CommandPage findCommandPage(Criteria criteria, int page, int size) {
    try {
      return readOnlyTransaction.execute(status -> readCommandPage(criteria, page, size));
    } catch (DataAccessException | TransactionException exception) {
      throw ActivityException.upstreamUnavailable(rootMessage(exception));
    }
  }

  /**
   * 트랜잭션 안의 본문 — 페이지 번호가 두 기준을 오간다. 계약은 사람이 보는 번호라 1부터 세고, 데이터 접근 계층은 0부터 센다 — 그 변환이 이 한 줄에만 있어야 다른
   * 자리에서 한 칸씩 밀린 페이지가 나오지 않는다.
   */
  private CommandPage readCommandPage(Criteria criteria, int page, int size) {
    if (!registrationViewRepository.existsById(criteria.animeId())) {
      throw ActivityException.notFound(
          "anime %d is not on the registration surface".formatted(criteria.animeId()));
    }
    Page<CommandActivityRow> found =
        adminActivityViewRepository.findCommandPage(
            criteria.animeId(),
            commandTypesOf(criteria.group()),
            actorPatternOf(criteria.actor()),
            criteria.from() == null ? NO_LOWER_BOUND : criteria.from(),
            criteria.to() == null ? NO_UPPER_BOUND : criteria.to(),
            PageRequest.of(page - 1, size));
    CommandSummaryRow summary = adminActivityViewRepository.findCommandSummary(criteria.animeId());
    return new CommandPage(
        found.getContent(),
        found.getTotalElements(),
        summary.getTotalCount(),
        summary.getOpenCount(),
        summary.getCanceledCount());
  }

  /**
   * 상태 전이 한 페이지와 작품 전체 건수 — 명령 기록과 같은 읽기 전용 트랜잭션 하나(작품 존재 → 페이지 → 건수 → 요약).
   *
   * @throws ActivityException 작품이 등록 표면에 없으면 404, 계약 DB 장애면 503
   */
  public TransitionPage findTransitionPage(TransitionCriteria criteria, int page, int size) {
    try {
      return readOnlyTransaction.execute(status -> readTransitionPage(criteria, page, size));
    } catch (DataAccessException | TransactionException exception) {
      throw ActivityException.upstreamUnavailable(rootMessage(exception));
    }
  }

  private TransitionPage readTransitionPage(TransitionCriteria criteria, int page, int size) {
    if (!registrationViewRepository.existsById(criteria.animeId())) {
      throw ActivityException.notFound(
          "anime %d is not on the registration surface".formatted(criteria.animeId()));
    }
    TransitionGroup group = criteria.group();
    Page<TransitionRow> found =
        viewTransitionViewRepository.findTransitionPage(
            criteria.animeId(),
            group == null ? TransitionGroup.ActorKind.ANY.sqlValue() : group.actorKind().sqlValue(),
            group == null ? NO_CAUSE : group.cause(),
            actorPatternOf(criteria.actor()),
            criteria.from() == null ? NO_LOWER_BOUND : criteria.from(),
            criteria.to() == null ? NO_UPPER_BOUND : criteria.to(),
            PageRequest.of(page - 1, size));
    long totalCount = viewTransitionViewRepository.countTransitions(criteria.animeId());
    return new TransitionPage(found.getContent(), found.getTotalElements(), totalCount);
  }

  /** 갈래를 유형 목록으로 전개한다 — 쉼표로 잇는 것은 SQL이 그것을 배열로 되가르기 때문이다. 유형 슬러그에 쉼표는 없다. */
  private static String commandTypesOf(CommandGroup group) {
    return group == null ? NO_COMMAND_TYPES : String.join(",", group.commandTypes());
  }

  /**
   * 부분일치 패턴 — 검색어 안의 와일드카드를 리터럴로 만든다.
   *
   * <p>이스케이프 문자 자신을 먼저 바꾸는 순서가 중요하다. 나중에 바꾸면 방금 붙인 이스케이프 문자까지 다시 이스케이프돼 패턴이 뒤틀린다. 로케일을 고정하는 것은 일부
   * 언어에서 대문자 I가 점 없는 소문자로 접혀, 같은 검색어가 서버 로케일에 따라 다른 결과를 내는 것을 막기 위해서다(대시보드 검색과 같은 규칙).
   */
  private static String actorPatternOf(String actor) {
    if (actor == null) {
      return ANY_ACTOR;
    }
    String escaped =
        actor
            .replace(LIKE_ESCAPE, LIKE_ESCAPE + LIKE_ESCAPE)
            .replace("%", LIKE_ESCAPE + "%")
            .replace("_", LIKE_ESCAPE + "_");
    return "%" + escaped.toLowerCase(Locale.ROOT) + "%";
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  /**
   * 검증을 마친 조회 조건.
   *
   * @param animeId 대상 작품
   * @param group 명령 갈래. {@code null}이면 걸지 않는다
   * @param actor 적재자 이름 검색어(트림 완료). {@code null}이면 걸지 않는다
   * @param from 적재 시각 하한(포함). {@code null}이면 없다
   * @param to 적재 시각 상한(미포함). {@code null}이면 없다
   */
  public record Criteria(
      long animeId, CommandGroup group, String actor, Instant from, Instant to) {}

  /**
   * 페이지 한 장과 작품 전체 요약.
   *
   * @param rows 이 페이지의 행 — 정렬은 조회가 이미 끝냈다
   * @param filteredCount 필터 결과 건수 — 페이지네이션이 이 값으로 선다
   * @param totalCount 작품 전체 명령 건수(필터 무관)
   * @param openCount 작품 전체 소화 대기 건수
   * @param canceledCount 작품 전체 취소 건수
   */
  public record CommandPage(
      List<CommandActivityRow> rows,
      long filteredCount,
      long totalCount,
      long openCount,
      long canceledCount) {

    public CommandPage {
      rows = rows == null ? List.of() : List.copyOf(rows);
    }
  }

  /**
   * 검증을 마친 전이 조회 조건.
   *
   * @param group 전이 갈래. {@code null}이면 걸지 않는다
   * @param actor 사람 이름 검색어(트림 완료). {@code null}이면 걸지 않는다 — 파이프라인 전이는 이 축의 대상이 아니다
   * @param from 발생 시각 하한(포함). {@code null}이면 없다
   * @param to 발생 시각 상한(미포함). {@code null}이면 없다
   */
  public record TransitionCriteria(
      long animeId, TransitionGroup group, String actor, Instant from, Instant to) {}

  /**
   * 전이 페이지 한 장과 작품 전체 건수.
   *
   * @param rows 이 페이지의 행 — 전이 번호 내림차순
   * @param filteredCount 필터 결과 건수
   * @param totalCount 작품 전체 전이 건수(필터 무관)
   */
  public record TransitionPage(List<TransitionRow> rows, long filteredCount, long totalCount) {

    public TransitionPage {
      rows = rows == null ? List.of() : List.copyOf(rows);
    }
  }
}
