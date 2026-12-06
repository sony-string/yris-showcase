package com.yris.admin.review.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.OpenCommandCountRow;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.FactCommandWriter;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewStateRow;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.exception.ReviewException.Conflict;
import com.yris.admin.review.service.ApprovalPolicy.ViewState;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 검수 조작 4종이 파이프라인 계약에 닿는 <strong>유일한 창구</strong> — 전이·검역 유지 확인·대표 판 선택·명령 적재.
 *
 * <p><strong>판정을 먼저 하고 부른다.</strong> 계약 함수의 승인 가드는 활성 판·검증 상태·검역 무플래그까지라 명령 잔존·격리·원어 형제 자격을 거절하지
 * 않고, 부적격은 예외가 아니라 0행으로 조용히 빠진다. 그래서 사전 판정이 그 조건들의 집행 지점이고, 걸린 뷰·조건을 응답에 실어 화면이 문구를 가르게 한다.
 *
 * <p><strong>그래도 반환 행 수를 센다.</strong> 판정과 호출 사이의 짧은 창에서 재물질화 강등·다른 어드민의 조작이 끼면 계약이 전량을 되돌리고 빈 목록을
 * 준다 — 행 수가 요청 수와 다르면 런타임 예외로 던져 쓰기 트랜잭션을 되돌린다. 승인 밖 갈래는 계약이 원자가 아니라 이 롤백이 유일한 장치다.
 *
 * <p><strong>문면 대조는 경합 폴백과 어휘 판정 전용이다.</strong> 정상 경로는 사전 판정이 4xx로 선차단하고, 여기 매칭이 하는 일은 계약이 예외로 말하는
 * 거절(동반 승인 불가·게시 중·억제 중·어휘 위반)을 5xx가 아닌 제 사유로 돌려주는 것이다. 접두가 맞지 않는 거절은 서버 결함이라 그대로 올린다.
 *
 * <p>사전 판정의 재료는 <strong>프로젝션</strong>으로 읽는다. 호출 뒤 같은 트랜잭션에서 다시 읽어 사유를 가릴 때 엔티티 조회는 영속성 컨텍스트의 낡은 값을
 * 돌려주기 때문이다. 트랜잭션 매니저 이름을 매번 적는 규율의 근거는 {@code yris-docs/context/backend/cross-database.md} 참조.
 */
@Service
public class ReviewContractGateway {

  /** plpgsql이 명시로 던진 거절의 SQLState. 연결·타임아웃 같은 장애와 갈라 보려면 이 값이 기준이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 드라이버가 서버 메시지 앞에 붙이는 머리 — 접두 대조 전에 걷어 낸다. */
  private static final String DRIVER_MESSAGE_PREFIX = "ERROR: ";

  /** 동반 승인 거절 문면 끝에 실리는 걸린 키의 형태 — {@code 작품:경계:블록}. */
  private static final Pattern COMPANION_LABEL = Pattern.compile("(\\d+):(\\d+):([A-Za-z0-9-]+)");

  /** 대표 판 선택의 사유 어휘. */
  private static final String REASON_PUBLISHED = "published";

  private static final String REASON_SUPPRESSED = "suppressed";
  private static final String REASON_ALREADY_ACTIVE = "already-active";

  private final JdbcClient guideGenJdbcClient;
  private final ReviewQueueViewRepository reviewQueueViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final FactCommandWriter factCommandWriter;
  private final ObjectMapper objectMapper;

  public ReviewContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      ReviewQueueViewRepository reviewQueueViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      FactCommandWriter factCommandWriter,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.reviewQueueViewRepository = reviewQueueViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.factCommandWriter = factCommandWriter;
    this.objectMapper = objectMapper;
  }

  /**
   * 상태 전이 — 사전 판정 통과분만 계약 함수에 <strong>한 번</strong> 넘긴다.
   *
   * @param viewKeys 대상 뷰(중복 제거·순서 유지). 검역 해제·승인 취소는 하나뿐이어야 한다(service가 보장한다)
   * @param targetStatus 목표 상태 — 검증 상태·승인·초안 중 하나
   * @param reason 자유 서식 사유. 없으면 {@code null}
   * @param actorName 판정자 — 인증 컨텍스트에서 온다
   * @throws ReviewException 대상 부재 404 · 사전 판정·경합 409 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public void promote(
      List<ViewKey> viewKeys, String targetStatus, String reason, String actorName) {
    Snapshot snapshot = snapshot(viewKeys, true);
    List<Conflict> conflicts = conflicts(viewKeys, targetStatus, snapshot);
    if (!conflicts.isEmpty()) {
      throw transitionConflict(
          "transition to %s rejected before contract".formatted(targetStatus), conflicts);
    }

    long transitioned = callPromote(viewKeys, targetStatus, reason, actorName);
    if (transitioned != viewKeys.size()) {
      List<Conflict> latest = conflicts(viewKeys, targetStatus, snapshot(viewKeys, false));
      if (latest.isEmpty()) {
        String fallback =
            ContractFunctionSql.STATUS_VALIDATED.equals(targetStatus)
                ? ApprovalPolicy.CONDITION_GATE_UNKNOWN
                : ApprovalPolicy.CONDITION_STATUS;
        latest = viewKeys.stream().map(key -> new Conflict(key.serialize(), fallback)).toList();
      }
      throw transitionConflict(
          "contract transitioned %d of %d views to %s"
              .formatted(transitioned, viewKeys.size(), targetStatus),
          latest);
    }
  }

  /**
   * 검역 유지 확인 — 상태는 그대로, 확인자·시각만 남긴다.
   *
   * <p>재확인도 성공이고 스탬프는 마지막 확인으로 갱신된다(계약이 덮어쓴다). 반환이 0행이면 판정과 호출 사이에 검역이 풀렸거나 판이 바뀐 것이라 같은 사유로 거절한다.
   *
   * @throws ReviewException 대상 부재 404 · 검역 없음 409 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public void confirmQuarantineHold(ViewKey viewKey, String actorName) {
    ReviewStateRow state = findState(viewKey).orElseThrow(() -> viewMissing(viewKey));
    if (!state.getSignalForwardBleed()) {
      throw ReviewException.noQuarantine(
          "view %s has no quarantine signal".formatted(viewKey.serialize()));
    }

    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("viewKeys", writeKeyArray(List.of(viewKey)));
    parameters.put("actorName", actorName);
    Long stamped =
        call(
            () ->
                guideGenJdbcClient
                    .sql(ContractFunctionSql.CONFIRM_QUARANTINE_HOLD)
                    .params(parameters)
                    .query(Long.class)
                    .single(),
            rejection -> null);
    if (stamped == null || stamped == 0) {
      throw ReviewException.noQuarantine(
          "quarantine of view %s was released while confirming".formatted(viewKey.serialize()));
    }
  }

  /**
   * 대표 판 지정 — 활성 포인터만 옮긴다.
   *
   * <p>이미 대표·게시 중은 사전 판정으로(계약과 같은 순서), 억제 중은 계약 뷰에 원천 열이 없어 계약 예외 문면으로 가른다. 활성 판이 없는 뷰는 판정 없이 계약에
   * 넘긴다 — 뷰 부재와 어휘 위반을 계약이 서로 다른 문면으로 갈라 주기 때문이다.
   *
   * @throws ReviewException 뷰·판 부재 404 · 게시 중·억제 중·이미 대표 409 · 어휘 위반 400 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public void selectActiveVersion(ViewKey viewKey, int version, String actorName) {
    Optional<ReviewStateRow> state = findState(viewKey);
    if (state.isPresent()) {
      // 판정 순서는 계약과 같다 — 이미 대표인 판이 먼저, 게시 중이 그다음. 게시 중인 뷰의 대표 판을 다시 고른
      // 요청에 «게시 중»을 먼저 답하면 화면이 «바뀌는 것이 없다» 대신 «잠겨 있다»를 안내한다.
      if (state.get().getVersion() != null && state.get().getVersion() == version) {
        throw ReviewException.versionSelectConflict(
            "version %d of view %s is already active".formatted(version, viewKey.serialize()),
            REASON_ALREADY_ACTIVE);
      }
      if (ContractFunctionSql.STATUS_PUBLISHED.equals(state.get().getStatus())) {
        throw ReviewException.versionSelectConflict(
            "view %s is being served — its active version cannot be moved"
                .formatted(viewKey.serialize()),
            REASON_PUBLISHED);
      }
    }

    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("viewKey", writeKey(viewKey));
    parameters.put("targetVersion", version);
    parameters.put("actorName", actorName);
    parameters.put("reason", null);
    call(
        () ->
            guideGenJdbcClient
                .sql(ContractFunctionSql.SELECT_VIEW_VERSION)
                .params(parameters)
                .query(Boolean.class)
                .single(),
        rejection -> selectionRejection(rejection, viewKey, version));
  }

  /**
   * 명령 적재 — 생성된 명령 식별자를 돌려준다.
   *
   * <p>대상 뷰 실존은 활성 판 한 행이다. 그 판정을 계약 호출 <strong>뒤</strong>에 두는 것은 어휘 위반의 판정 주체가 계약이기 때문이다 — 뷰가 없을 때
   * 먼저 404를 내면 어휘 밖 블록 종류가 «없는 뷰»로 접혀 화면이 오타를 알 수 없다. 뷰가 없는데 계약이 받아들인 적재는 이 예외가 트랜잭션째 되돌린다.
   *
   * <p>실존은 화면이 보고 있는 뷰로 판정한다. 카드 삭제는 계약 대상 경계가 진행 회차라 그 경계에 같은 블록의 뷰가 없을 수 있다.
   *
   * @param viewKey 화면이 보고 있는 뷰 — 실존 판정 대상
   * @param targetKey 계약에 싣는 대상 뷰 — 카드 삭제만 {@code viewKey}와 경계가 다르다
   * @param correctionJson 계약 표기로 접은 교정값. 값 교정이 아니면 {@code null}
   * @throws ReviewException 어휘 위반 400 · 대상 부재 404 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public UUID enqueue(
      String commandType,
      ViewKey viewKey,
      ViewKey targetKey,
      String reason,
      String instruction,
      String correctionJson,
      String actorName) {
    boolean exists = findState(viewKey).isPresent();

    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", commandType);
    parameters.put("targetKey", writeKey(targetKey));
    parameters.put("correction", correctionJson);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    parameters.put("instruction", instruction);
    UUID commandId =
        call(
            () ->
                guideGenJdbcClient
                    .sql(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND)
                    .params(parameters)
                    .query(UUID.class)
                    .single(),
            ReviewContractGateway::enqueueRejection);
    if (!exists) {
      throw viewMissing(viewKey);
    }
    return commandId;
  }

  /**
   * 사실 목록 쓰기 — 겹친 대기 명령을 한 번씩 취소한 뒤 새 명령을 차례로 적재한다.
   *
   * <p>부르는 쪽의 트랜잭션에 합류한다. 취소·적재 중 하나라도 거절되면 그 트랜잭션째 되돌아가 취소도 남지 않는다 — 화면은 «전부 아니면 전무»를 전제로 저장 결과를
   * 그린다. 취소가 «이미 소화된 명령»으로 거절되면 그사이 소화가 끝난 것이라 사실이 바뀌었을 수 있어 사실 부재로 돌려준다(화면이 목록을 다시 받는다).
   *
   * @param cancellations 취소할 대기 명령과 그 사유 — 적재 시각순, 중복 없음
   * @param drafts 적재할 명령 — 항목 순
   * @return 적재한 명령 식별자 — {@code drafts} 순
   * @throws ReviewException 소화 경합 404 · 형태·어휘 위반 400 · 계약 장애 502
   */
  @Transactional("guideGenTransactionManager")
  public List<UUID> submitFactCommands(
      List<FactCancellation> cancellations, List<FactCommandDraft> drafts, String actorName) {
    for (FactCancellation cancellation : cancellations) {
      call(
          () -> {
            factCommandWriter.cancel(cancellation.commandId(), cancellation.reason(), actorName);
            return null;
          },
          rejection -> factCancelRejection(rejection, cancellation.commandId()));
    }
    List<UUID> commandIds = new ArrayList<>();
    for (FactCommandDraft draft : drafts) {
      commandIds.add(
          call(
              () ->
                  factCommandWriter.enqueue(
                      draft.targetKeyJson(), draft.correctionJson(), draft.reason(), actorName),
              ReviewContractGateway::factEnqueueRejection));
    }
    return commandIds;
  }

  /**
   * 사실 목록이 취소할 대기 명령 하나.
   *
   * @param commandId 명령 식별자
   * @param reason 취소 사유
   */
  public record FactCancellation(UUID commandId, String reason) {}

  /**
   * 사실 목록이 적재할 명령 하나.
   *
   * @param targetKeyJson 계약 대상 키(4튜플 객체)
   * @param correctionJson 계약 표기 교정값
   * @param reason 머리말을 붙인 사유
   */
  public record FactCommandDraft(String targetKeyJson, String correctionJson, String reason) {}

  /** 목표 상태별 사전 판정 — 걸린 뷰와 조건. */
  private static List<Conflict> conflicts(
      List<ViewKey> viewKeys, String targetStatus, Snapshot snapshot) {
    List<Conflict> conflicts = new ArrayList<>();
    for (ViewKey key : viewKeys) {
      Optional<String> blocker;
      ViewState view = snapshot.state(key);
      if (view == null) {
        blocker = Optional.of(ApprovalPolicy.CONDITION_STATUS);
      } else if (ContractFunctionSql.STATUS_APPROVED.equals(targetStatus)) {
        blocker =
            ApprovalPolicy.approvalBlocker(
                view, snapshot.pendingCommands(key), snapshot.source(key));
      } else if (ContractFunctionSql.STATUS_VALIDATED.equals(targetStatus)) {
        blocker = ApprovalPolicy.releaseBlocker(view);
      } else {
        blocker = ApprovalPolicy.demoteBlocker(view);
      }
      blocker.ifPresent(condition -> conflicts.add(new Conflict(key.serialize(), condition)));
    }
    return conflicts;
  }

  private long callPromote(
      List<ViewKey> viewKeys, String targetStatus, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("viewKeys", writeKeyArray(viewKeys));
    parameters.put("targetStatus", targetStatus);
    parameters.put("actorName", actorName);
    parameters.put("reason", reason);
    Long transitioned =
        call(
            () ->
                guideGenJdbcClient
                    .sql(ContractFunctionSql.PROMOTE_VIEWS)
                    .params(parameters)
                    .query(Long.class)
                    .single(),
            rejection -> companionRejection(rejection, viewKeys));
    return transitioned == null ? 0 : transitioned;
  }

  /**
   * 동반 승인 거절 — 문면 끝의 걸린 키를 읽어 그 번역 뷰만 조건에 싣는다. 형태를 못 읽으면 번역 뷰 전부다.
   *
   * <p>이 거절은 계약 함수의 핸들러 밖에서 나므로 트랜잭션이 이미 중단된 상태다 — 다시 읽어 가릴 수 없고 문면이 유일한 재료다.
   */
  private static ReviewException companionRejection(String rejection, List<ViewKey> viewKeys) {
    if (!rejection.startsWith(ContractFunctionSql.COMPANION_APPROVAL_BLOCKED_MESSAGE)) {
      return null;
    }
    Set<String> blockedLabels = new HashSet<>();
    Matcher matcher = COMPANION_LABEL.matcher(rejection);
    while (matcher.find()) {
      blockedLabels.add(matcher.group());
    }
    List<Conflict> conflicts = new ArrayList<>();
    for (ViewKey key : viewKeys) {
      if (ApprovalPolicy.SOURCE_LANG.equals(key.lang())) {
        continue;
      }
      String label = key.animeIdText() + ":" + key.boundaryText() + ":" + key.blockType();
      if (blockedLabels.isEmpty() || blockedLabels.contains(label)) {
        conflicts.add(
            new Conflict(key.serialize(), ApprovalPolicy.CONDITION_SOURCE_NOT_APPROVABLE));
      }
    }
    return transitionConflict("contract rejected companion approval of the source view", conflicts);
  }

  /** 대표 판 선택의 계약 거절 — 부재 두 갈래 404, 게시 중·억제 중·이미 대표 409, 어휘 위반 400. */
  private static ReviewException selectionRejection(
      String rejection, ViewKey viewKey, int version) {
    if (rejection.startsWith(ContractFunctionSql.VIEW_MISSING_MESSAGE)) {
      return viewMissing(viewKey);
    }
    if (rejection.startsWith(ContractFunctionSql.VERSION_MISSING_MESSAGE)) {
      return ReviewException.notFound(
          "version %d of view %s does not exist".formatted(version, viewKey.serialize()));
    }
    if (rejection.startsWith(ContractFunctionSql.VIEW_PUBLISHED_MESSAGE)) {
      return ReviewException.versionSelectConflict(
          "view %s is being served".formatted(viewKey.serialize()), REASON_PUBLISHED);
    }
    if (rejection.startsWith(ContractFunctionSql.VIEW_SUPPRESSED_MESSAGE)) {
      return ReviewException.versionSelectConflict(
          "view %s is suppressed".formatted(viewKey.serialize()), REASON_SUPPRESSED);
    }
    if (rejection.startsWith(ContractFunctionSql.VERSION_ALREADY_ACTIVE_MESSAGE)) {
      return ReviewException.versionSelectConflict(
          "version %d of view %s is already active".formatted(version, viewKey.serialize()),
          REASON_ALREADY_ACTIVE);
    }
    return vocabularyRejection(rejection);
  }

  /** 명령 적재의 계약 거절 — 어휘·필수 항목 위반만 400이고 나머지는 서버 결함이다. */
  private static ReviewException enqueueRejection(String rejection) {
    return vocabularyRejection(rejection);
  }

  /** 사실 목록 취소의 계약 거절 — 소화 경합만 사실 부재로 접고 나머지는 서버 결함이다. */
  private static ReviewException factCancelRejection(String rejection, UUID commandId) {
    if (rejection.startsWith(ContractFunctionSql.COMMAND_CONSUMED_MESSAGE)) {
      return ReviewException.factNotFound(
          "command %s was consumed while it was being replaced — the fact may have changed"
              .formatted(commandId));
    }
    return null;
  }

  /** 사실 목록 적재의 계약 거절 — 형태 검사·어휘 위반은 400, 나머지는 서버 결함이다. */
  private static ReviewException factEnqueueRejection(String rejection) {
    if (rejection.startsWith(ContractFunctionSql.DELTA_SHAPE_VIOLATION_MESSAGE)) {
      return ReviewException.invalidRequest("contract rejected the correction shape: " + rejection);
    }
    return vocabularyRejection(rejection);
  }

  /**
   * 어휘 위반의 문면 — 언어·블록 종류·명령 유형이 계약 어휘 밖이거나 필수 항목이 비었다.
   *
   * <p>행위자 결손은 같은 «필수» 낱말을 쓰지만 인증 컨텍스트가 보장하는 값이라 요청 오류가 아니다 — 먼저 걸러 서버 결함으로 올린다.
   */
  private static ReviewException vocabularyRejection(String rejection) {
    if (rejection.startsWith(ContractFunctionSql.ACTOR_REQUIRED_MESSAGE)) {
      return null;
    }
    if (rejection.contains(ContractFunctionSql.ENUM_VIOLATION_MESSAGE)
        || rejection.contains(ContractFunctionSql.REQUIRED_FIELD_MESSAGE)
        || rejection.startsWith(ContractFunctionSql.COMMAND_TYPE_INVALID_MESSAGE)) {
      return ReviewException.invalidRequest("contract rejected the request: " + rejection);
    }
    return null;
  }

  /**
   * 계약 호출을 감싼다.
   *
   * <p>plpgsql이 명시로 던진 거절은 문면을 {@code onRejection}에 넘겨 4xx로 접을 기회를 주고, 접히지 않으면 원래 예외를 그대로 올린다(서버
   * 결함). 그 밖의 실패(연결·타임아웃·권한)는 {@code contract-unavailable}이다 — 그대로 흘리면 전역 어드바이스가 Spring 4xx 경로에서
   * «요청이 틀렸다»로 덮을 수 있다.
   */
  private static <T> T call(
      Supplier<T> contractCall, java.util.function.Function<String, ReviewException> onRejection) {
    try {
      return contractCall.get();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (rejection == null) {
        throw ReviewException.contractUnavailable(rootMessage(exception));
      }
      ReviewException mapped = onRejection.apply(rejection);
      if (mapped != null) {
        throw mapped;
      }
      throw exception;
    }
  }

  /** 계약이 명시로 던진 거절의 문면 — 드라이버 머리를 걷은 값. 장애는 문면이 없어 {@code null}이다. */
  private static String rejectionMessage(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        String message = sqlException.getMessage();
        if (message == null) {
          return "";
        }
        return message.startsWith(DRIVER_MESSAGE_PREFIX)
            ? message.substring(DRIVER_MESSAGE_PREFIX.length())
            : message;
      }
    }
    return null;
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  private Optional<ReviewStateRow> findState(ViewKey viewKey) {
    return reviewQueueViewRepository.findState(
        viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType());
  }

  /**
   * 요청 뷰들이 사는 경계마다 상태 축과 미소화 명령 수를 한 번씩 읽는다.
   *
   * @param strict 참이면 활성 판이 없는 요청 키를 부재로 거절한다. 호출 뒤 사유를 다시 가릴 때는 거짓이다 — 그사이 사라진 판은 상태 조건으로 접힌다
   */
  private Snapshot snapshot(List<ViewKey> viewKeys, boolean strict) {
    Map<ViewKey, ViewState> states = new HashMap<>();
    Map<ViewKey, Long> pending = new HashMap<>();
    Set<String> visited = new HashSet<>();
    for (ViewKey key : viewKeys) {
      String boundaryKey = key.animeIdText() + ":" + key.boundaryText();
      if (!visited.add(boundaryKey)) {
        continue;
      }
      for (ReviewStateRow row :
          reviewQueueViewRepository.findStates(key.animeId(), key.boundaryN())) {
        states.put(
            new ViewKey(row.getAnimeId(), row.getBoundaryN(), row.getLang(), row.getBlockType()),
            ViewState.of(row));
      }
      for (OpenCommandCountRow row :
          adminActivityViewRepository.countOpenCommandsByView(
              key.animeId(), key.animeIdText(), key.boundaryText())) {
        pending.put(
            new ViewKey(key.animeId(), key.boundaryN(), row.getLang(), row.getBlockType()),
            row.getOpenCount());
      }
    }
    if (strict) {
      for (ViewKey key : viewKeys) {
        if (!states.containsKey(key)) {
          throw viewMissing(key);
        }
      }
    }
    return new Snapshot(states, pending);
  }

  private static ReviewException transitionConflict(String detail, List<Conflict> conflicts) {
    return ReviewException.transitionConflict(
        detail + ": " + conflicts.stream().map(c -> c.viewKey() + " " + c.condition()).toList(),
        conflicts);
  }

  private static ReviewException viewMissing(ViewKey viewKey) {
    return ReviewException.notFound("view %s does not exist".formatted(viewKey.serialize()));
  }

  /** 키 하나 — 계약이 받는 4튜플 객체. */
  private String writeKey(ViewKey viewKey) {
    return objectMapper.writeValueAsString(keyObject(viewKey));
  }

  /** 키 목록 — 계약이 받는 4튜플 객체의 배열. */
  private String writeKeyArray(List<ViewKey> viewKeys) {
    return objectMapper.writeValueAsString(viewKeys.stream().map(this::keyObject).toList());
  }

  private Map<String, Object> keyObject(ViewKey viewKey) {
    Map<String, Object> object = new LinkedHashMap<>();
    object.put("anime_id", viewKey.animeId());
    object.put("boundary_n", viewKey.boundaryN());
    object.put("lang", viewKey.lang());
    object.put("block_type", viewKey.blockType());
    return object;
  }

  /** 한 시점의 판정 재료 — 요청 뷰가 사는 경계들의 상태 축과 미소화 명령 수. */
  private record Snapshot(Map<ViewKey, ViewState> states, Map<ViewKey, Long> pending) {

    ViewState state(ViewKey key) {
      return states.get(key);
    }

    long pendingCommands(ViewKey key) {
      return pending.getOrDefault(key, 0L);
    }

    /** 같은 4튜플의 원어(EN) 형제 — 대상이 원어 행이면 {@code null}이고 판정에서 보지 않는다. */
    ViewState source(ViewKey key) {
      if (ApprovalPolicy.SOURCE_LANG.equals(key.lang())) {
        return null;
      }
      return states.get(
          new ViewKey(key.animeId(), key.boundaryN(), ApprovalPolicy.SOURCE_LANG, key.blockType()));
    }
  }
}
