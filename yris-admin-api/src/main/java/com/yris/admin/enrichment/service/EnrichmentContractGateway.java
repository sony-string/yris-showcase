package com.yris.admin.enrichment.service;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.entity.EnrichmentQueueView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.EnrichmentDecisionRow;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.EnrichmentQueueViewRepository;
import com.yris.admin.enrichment.exception.EnrichmentException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 이 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong>.
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}에, 함수 이름은 {@link
 * ContractFunctionSql}의 SQL 상수에 산다. 이 클래스가 아는 것은 그 상수와 저장소 메서드의 이름뿐이라, 파이프라인이 계약을 개명해도 고칠 자리가
 * {@code crossdb/guidegen/} 안이다.
 *
 * <p><strong>목록의 두 조회는 읽기 전용 트랜잭션 하나 안에서 돈다.</strong> 시점이 갈리면 「목록엔 대기 후보인데 축은 반영 대기」가 나오고, 화면은 그것을
 * 자기 버그로 읽는다. 경계를 애노테이션이 아니라 {@link TransactionTemplate}으로 여는 것은 <strong>연결 실패를 이 클래스가 잡기
 * 위해서</strong>다 — 프록시가 트랜잭션을 여는 자리에서 난 실패는 메서드 안의 {@code catch}에 닿지 않는다. 그 실패가 5xx로 새면 빈 큐(200·0건)와
 * 조회 실패가 화면에서 갈리지 않는다.
 *
 * <p><strong>계약 호출 실패를 두 갈래로 가른다.</strong> plpgsql {@code RAISE EXCEPTION}은 SQLState {@code P0001}로
 * 오는데 그것은 「규칙이 갈렸다」라 재시도가 영영 실패한다. 연결·타임아웃은 「지금 안 된다」라 재시도가 곧 복구다. 문자열이 아니라 SQLState로 가르는 것은 계약 문면이
 * 바뀌어도 판정이 뒤집히지 않게 하기 위해서다.
 *
 * <p><strong>회수만 문면 대조 폴백이 하나 얹힌다.</strong> 취소와 소화가 경합하는 짧은 창에서 「이미 소화된 명령」 거부가 오면 그것은 규칙 갈림이 아니라
 * 늦음이라 소화됨으로 옮긴다({@link ContractFunctionSql} 규약 — 문면 대조는 경합 폴백 전용이다).
 *
 * <p>경계마다 트랜잭션 매니저 이름을 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외
 * 없이</strong> 성공한다.
 */
@Service
public class EnrichmentContractGateway {

  /** plpgsql {@code RAISE EXCEPTION}의 SQLState. 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 드라이버가 서버 메시지 앞에 붙이는 머리 — 접두 대조 전에 걷어 낸다. */
  private static final String DRIVER_MESSAGE_PREFIX = "ERROR: ";

  /** 판정 명령의 대상 키가 담는 후보 식별자 칸 — 계약이 이 두 유형에 강제하는 유일한 키다. */
  private static final String TARGET_KEY_CANDIDATE_ID = "candidate_id";

  private final JdbcClient guideGenJdbcClient;
  private final EnrichmentQueueViewRepository enrichmentQueueViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate readOnlyTransaction;

  public EnrichmentContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      EnrichmentQueueViewRepository enrichmentQueueViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      ObjectMapper objectMapper,
      @Qualifier("guideGenTransactionManager")
          PlatformTransactionManager guideGenTransactionManager) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.enrichmentQueueViewRepository = enrichmentQueueViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.objectMapper = objectMapper;
    this.readOnlyTransaction = new TransactionTemplate(guideGenTransactionManager);
    this.readOnlyTransaction.setReadOnly(true);
  }

  /**
   * 대기 후보 한 쪽과 그 작품의 미소화 판정 명령 — <strong>한 시점</strong>에서 읽는다.
   *
   * <p>판정 명령의 모수는 쪽으로 자른 후보가 아니라 그 작품의 미소화 판정 전량이다. 쪽 나누기의 이점이 이 조회에서 새지 않는 근거는 둘이다 — 그 조회가 드는 것은
   * 명령 행의 다섯 칸뿐이고, 후보당 미소화 판정이 최대 1건이라 건수가 그 작품의 대기 후보 수를 넘을 수 없다.
   *
   * @param criteria 검증을 마친 좁히기 조건
   * @param page 1부터 세는 쪽 번호
   * @param size 접기를 마친 쪽 크기
   * @throws EnrichmentException 계약 접근이 실패하면 {@code upstream-unavailable}
   */
  public CandidatePage readCandidatePage(Criteria criteria, int page, int size) {
    try {
      return readOnlyTransaction.execute(status -> readPage(criteria, page, size));
    } catch (DataAccessException | TransactionException exception) {
      throw EnrichmentException.upstreamUnavailable(rootMessage(exception));
    }
  }

  /**
   * 트랜잭션 안의 본문 — 쪽 번호가 두 기준을 오간다. 계약은 사람이 보는 번호라 1부터 세고, 데이터 접근 계층은 0부터 센다. 그 변환이 이 한 줄에만 있어야 다른
   * 자리에서 한 칸씩 밀린 쪽이 나오지 않는다.
   */
  private CandidatePage readPage(Criteria criteria, int page, int size) {
    Page<EnrichmentQueueView> found =
        enrichmentQueueViewRepository.findCandidatePage(
            criteria.animeId(),
            criteria.episodeFrom(),
            criteria.episodeTo(),
            criteria.blockType(),
            criteria.failedCondition() == null ? null : criteria.failedCondition().slug(),
            PageRequest.of(page - 1, size));
    List<EnrichmentDecisionRow> openDecisions =
        readDecisions(criteria.animeId(), null, AdminActivityView.STATE_OPEN);
    return new CandidatePage(found.getContent(), found.getTotalElements(), openDecisions);
  }

  /**
   * 후보 한 건 — 실존과 작품 일치를 한 조회가 함께 판정한다.
   *
   * @throws EnrichmentException 계약 접근이 실패하면 {@code upstream-unavailable}
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<EnrichmentQueueView> findCandidate(long animeId, UUID candidateId) {
    try {
      return enrichmentQueueViewRepository.findByAnimeIdAndCandidateId(animeId, candidateId);
    } catch (DataAccessException exception) {
      throw EnrichmentException.upstreamUnavailable(rootMessage(exception));
    }
  }

  /**
   * 그 후보의 판정 명령 — 최신순.
   *
   * @param activityState 좁힐 산출 상태. {@code null}이면 상태를 가리지 않는다(회수의 세 갈래가 그렇게 읽는다)
   * @throws EnrichmentException 계약 접근이 실패하면 {@code upstream-unavailable}
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<EnrichmentDecisionRow> findDecisions(
      long animeId, UUID candidateId, String activityState) {
    return readDecisions(animeId, candidateId, activityState);
  }

  private List<EnrichmentDecisionRow> readDecisions(
      long animeId, UUID candidateId, String activityState) {
    return adminActivityViewRepository.findEnrichmentDecisions(
        animeId, candidateId == null ? null : candidateId.toString(), activityState);
  }

  /**
   * 판정 명령을 적재한다 — <strong>즉시 반영이 아니다</strong>. 다음 증분 잡이 이 명령을 집어 간다.
   *
   * <p>교정값을 싣지 않는다(계약이 이 두 유형에 그것을 금지한다). 수리 지침 자리는 공용 호출문에 애초에 없다.
   *
   * @param reason 감사 사유. 승격은 비어도 되고 반려는 부르는 쪽이 이미 관문을 통과시켰다
   * @throws EnrichmentException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code
   *     upstream-unavailable}
   */
  @Transactional(transactionManager = "guideGenTransactionManager")
  public void enqueueDecision(
      UUID candidateId, Decision decision, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", decision.commandType());
    parameters.put(
        "targetKey",
        objectMapper.writeValueAsString(Map.of(TARGET_KEY_CANDIDATE_ID, candidateId.toString())));
    parameters.put("correction", null);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    // 수리 지침은 재생성형 전용이라 판정 명령은 빈 자리로 보낸다 — 계약 함수의 6번째 인자.
    parameters.put("instruction", null);
    try {
      guideGenJdbcClient
          .sql(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND)
          .params(parameters)
          .query(String.class)
          .single();
    } catch (DataAccessException exception) {
      throw translate(exception);
    }
  }

  /**
   * 미소화 판정 명령을 회수한다 — 물리 삭제가 아니라 취소 스탬프다.
   *
   * <p>호출 뒤 다시 읽지 않는다. 응답에 실을 값이 없고, 화면이 곧바로 목록을 다시 읽어 축이 바뀐 것을 확인한다.
   *
   * @throws EnrichmentException 취소·소화 경합으로 「이미 소화된 명령」 거부가 오면 {@code command-consumed}, 그 밖의 계약 거부는
   *     {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  @Transactional(transactionManager = "guideGenTransactionManager")
  public void cancelDecision(UUID commandId, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandId", commandId);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    try {
      guideGenJdbcClient
          .sql(ContractFunctionSql.CANCEL_REVIEW_COMMAND)
          .params(parameters)
          .query(Boolean.class)
          .single();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (startsWith(rejection, ContractFunctionSql.COMMAND_CONSUMED_MESSAGE)) {
        throw EnrichmentException.commandConsumed(
            "command %s was consumed while cancelling".formatted(commandId));
      }
      throw translate(exception);
    }
  }

  /** 계약 호출 실패를 두 갈래로 옮긴다 — 형태 검증 거부인가, 장애인가. */
  private static EnrichmentException translate(DataAccessException exception) {
    if (rejectionMessage(exception) != null) {
      return EnrichmentException.contractRejected(rootMessage(exception));
    }
    return EnrichmentException.upstreamUnavailable(rootMessage(exception));
  }

  /** 계약이 명시로 던진 거절의 문면. 장애(연결·타임아웃)는 문면이 없어 {@code null}이다. */
  private static String rejectionMessage(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        return sqlException.getMessage();
      }
    }
    return null;
  }

  /** 드라이버 머리를 걷고 접두를 본다 — 문면 전체가 아니라 앞부분만 대조해 사유 갈래만 읽는다. */
  private static boolean startsWith(String rejection, String prefix) {
    if (rejection == null) {
      return false;
    }
    String message =
        rejection.startsWith(DRIVER_MESSAGE_PREFIX)
            ? rejection.substring(DRIVER_MESSAGE_PREFIX.length())
            : rejection;
    return message.startsWith(prefix);
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  /**
   * 검증을 마친 좁히기 조건.
   *
   * @param animeId 대상 작품
   * @param episodeFrom 회차 하한(포함). {@code null}이면 걸지 않는다
   * @param episodeTo 회차 상한(포함). {@code null}이면 걸지 않는다
   * @param blockType 블록 종류(트림 완료). {@code null}이면 걸지 않는다
   * @param failedCondition 미통과 조건 한 축. {@code null}이면 걸지 않는다
   */
  public record Criteria(
      long animeId,
      Integer episodeFrom,
      Integer episodeTo,
      String blockType,
      FailedCondition failedCondition) {}

  /**
   * 쪽 한 장과 그 작품의 미소화 판정 명령.
   *
   * @param rows 이 쪽의 후보 — 정렬은 조회가 이미 끝냈다
   * @param totalCount 좁힌 뒤의 전체 건수 — 「큐가 실제로 비었다」가 이 값 0으로 성립한다
   * @param openDecisions 그 작품의 미소화 판정 명령 전량 — 행마다 축을 붙이는 재료다
   */
  public record CandidatePage(
      List<EnrichmentQueueView> rows, long totalCount, List<EnrichmentDecisionRow> openDecisions) {

    public CandidatePage {
      rows = rows == null ? List.of() : List.copyOf(rows);
      openDecisions = openDecisions == null ? List.of() : List.copyOf(openDecisions);
    }
  }
}
