package com.yris.admin.character.service;

import com.yris.admin.character.dto.interdomain.result.CharacterListResult.CastMatch;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Member;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Name;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Pending;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Signals;
import com.yris.admin.character.dto.interdomain.result.CharacterListResult.Split;
import com.yris.admin.character.exception.CharacterException;
import com.yris.admin.character.service.CharacterDecisionValidator.CharacterDecision;
import com.yris.admin.character.service.CharacterListAssembler.CastRow;
import com.yris.admin.character.service.CharacterListAssembler.IdentityRow;
import com.yris.admin.character.service.CharacterListAssembler.Snapshot;
import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.entity.CharacterCastView;
import com.yris.admin.crossdb.guidegen.entity.CharacterIdentityView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.CharacterCastViewRepository;
import com.yris.admin.crossdb.guidegen.repository.CharacterIdentityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * 등장인물 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong> — 뷰 셋을 읽고, 결정을 적재하고, 거두고, 거절을 응답 갈래로 옮긴다.
 *
 * <p><strong>거절은 SQLState로 먼저 가르고 머리말로 다시 가른다.</strong> plpgsql이 명시로 던진 거절({@code P0001})만 «규칙이
 * 갈렸다»이고 그 밖은 «지금 안 된다»(장애)다. 등장인물 결정의 거절 문면은 머리말 셋으로 시작해 형태 위반 400 · 대기 중 409 · 거부 409로 옮기고, 응답의
 * {@code detail}에는 머리말 뒤 문장만 싣는다. 머리말이 없는 거절도 계약의 거절이라 거부로 접는다.
 *
 * <p>쓰기는 트랜잭션을 열지 않는다. 함수 한 번이 문장 한 번이고, 대기 검사의 대상 잠금도 그 문장의 트랜잭션 안에서 끝난다. 트랜잭션 매니저 이름을 매번 적는 규율의
 * 근거는 {@code yris-docs/context/backend/cross-database.md} 참조.
 */
@Service
public class CharacterContractGateway {

  /** plpgsql이 명시로 던진 거절의 SQLState. 연결·타임아웃 같은 장애와 갈라 보려면 이 값이 기준이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 드라이버가 서버 메시지 앞에 붙이는 머리 — 서버 메시지 필드를 못 읽을 때만 걷어 낸다. */
  private static final String DRIVER_MESSAGE_PREFIX = "ERROR: ";

  private final JdbcClient guideGenJdbcClient;
  private final CharacterIdentityViewRepository identityViewRepository;
  private final CharacterCastViewRepository castViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final ObjectMapper objectMapper;

  public CharacterContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      CharacterIdentityViewRepository identityViewRepository,
      CharacterCastViewRepository castViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.identityViewRepository = identityViewRepository;
    this.castViewRepository = castViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 목록 한 번의 재료 — 인물 엔티티 · 출연 목록 · 반영 대기 결정을 <strong>한 읽기 트랜잭션</strong>에서 읽는다.
   *
   * <p>세 조회의 시점이 갈리면 «대기 결정은 있는데 붙을 행에는 없음»이 생긴다. 셋 다 작품 하나의 전량이라 행마다 다시 묻는 조회가 없다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Snapshot snapshot(long animeId) {
    return new Snapshot(
        identityViewRepository.findByAnimeIdOrderByEntityIdAsc(animeId).stream()
            .map(this::toIdentityRow)
            .toList(),
        castViewRepository.findByAnimeIdOrderByEntityRefAsc(animeId).stream()
            .map(this::toCastRow)
            .toList(),
        adminActivityViewRepository
            .findByAnimeIdAndCommandTypeInAndActivityStateOrderByCreatedAtDescCommandIdAsc(
                animeId, ContractFunctionSql.CHARACTER_DECISION_TYPES, AdminActivityView.STATE_OPEN)
            .stream()
            .map(this::toPending)
            .toList());
  }

  /**
   * 명령 한 건 — 취소가 종류·작품·상태를 판정하는 재료다.
   *
   * @return 그 번호의 명령이 없으면 비어 있다
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<AdminActivityView> findCommand(UUID commandId) {
    return adminActivityViewRepository.findById(commandId);
  }

  /**
   * 결정 하나를 적재한다 — <strong>즉시 반영이 아니다</strong>. 다음 반영 실행이 소화한다. 수리 지침은 싣지 않는다(계약이 이 유형들에 금지한다).
   *
   * @return 새 명령 번호
   * @throws CharacterException 형태 위반 400 · 대기 중 409(걸린 명령 번호 동봉) · 계약 거부 409 · 장애 503
   */
  public UUID enqueue(CharacterDecision decision, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", decision.commandType());
    parameters.put("targetKey", objectMapper.writeValueAsString(decision.targetKey()));
    parameters.put(
        "correction",
        decision.correction() == null
            ? null
            : objectMapper.writeValueAsString(decision.correction()));
    parameters.put("reason", decision.reason());
    parameters.put("actorName", actorName);
    parameters.put("instruction", null);
    return call(
        ContractFunctionSql.ENQUEUE_REVIEW_COMMAND,
        parameters,
        UUID.class,
        CharacterException::contractRejected);
  }

  /**
   * 반영 대기 결정 하나를 거둔다 — 행은 남고 취소 스탬프만 붙는다. 이미 취소된 명령에 다시 걸어도 성공이다(계약이 최초 스탬프를 지킨다).
   *
   * <p>이 함수의 거부 머리말은 «이미 반영됐다» 한 갈래뿐이다 — 부르기 전 판정과 호출 사이에 소화가 끼어든 경합이라 {@code command-consumed}로
   * 옮긴다.
   *
   * @throws CharacterException 형태 위반 400 · 이미 반영됨 409 · 장애 503
   */
  public void cancel(UUID commandId, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandId", commandId);
    parameters.put("reason", reason);
    parameters.put("actorName", actorName);
    call(
        ContractFunctionSql.CANCEL_REVIEW_COMMAND,
        parameters,
        Boolean.class,
        CharacterException::commandConsumed);
  }

  /**
   * 계약 함수 한 번.
   *
   * @param onRejected 「등장인물 결정 거부」 머리말의 거절을 옮길 갈래 — 적재와 취소에서 뜻이 다르다
   */
  private <T> T call(
      String sql,
      Map<String, Object> parameters,
      Class<T> resultType,
      Function<String, CharacterException> onRejected) {
    try {
      return guideGenJdbcClient.sql(sql).params(parameters).query(resultType).single();
    } catch (DataAccessException exception) {
      String rejection = rejectionMessage(exception);
      if (rejection == null) {
        throw CharacterException.upstreamUnavailable(rootMessage(exception));
      }
      if (rejection.startsWith(ContractFunctionSql.CHARACTER_SHAPE_VIOLATION_MESSAGE)) {
        throw CharacterException.invalidRequest(
            sentence(rejection, ContractFunctionSql.CHARACTER_SHAPE_VIOLATION_MESSAGE));
      }
      if (rejection.startsWith(ContractFunctionSql.CHARACTER_DECISION_PENDING_MESSAGE)) {
        throw CharacterException.decisionPending(
            sentence(rejection, ContractFunctionSql.CHARACTER_DECISION_PENDING_MESSAGE));
      }
      if (rejection.startsWith(ContractFunctionSql.CHARACTER_DECISION_REJECTED_MESSAGE)) {
        throw onRejected.apply(
            sentence(rejection, ContractFunctionSql.CHARACTER_DECISION_REJECTED_MESSAGE));
      }
      throw CharacterException.contractRejected(rejection);
    }
  }

  private IdentityRow toIdentityRow(CharacterIdentityView view) {
    return new IdentityRow(
        view.getRootEntityId(),
        new Member(
            view.getEntityId(),
            names(view.getNames()),
            view.getDisplayKo(),
            view.getMergeOrigin(),
            view.isMergeLocked(),
            view.getFactCount(),
            view.getSplitFromEpisode() == null
                ? null
                : new Split(view.getSplitFromEpisode(), view.getSplitInto())),
        view.isConfident(),
        view.getNameClass(),
        view.getCastDesignation(),
        view.getCastMatch() == null
            ? null
            : new CastMatch(view.getCastMatch(), view.getCastMatchKind()),
        strings(view.getCastCandidates()),
        new Signals(
            view.isCastUnmatched(),
            view.isCastDropped(),
            view.isPortraitGap(),
            view.getSuspicionReasons()),
        view.getPortraitCast(),
        view.getPortraitReveal(),
        view.getObservedAt(),
        view.getSplitSource());
  }

  private CastRow toCastRow(CharacterCastView view) {
    return new CastRow(
        view.getCastId(),
        view.getNameFull(),
        view.getNameNative(),
        view.getRole(),
        strings(view.getAltNames()),
        strings(view.getAltSpoilerNames()),
        view.getPortraitKey(),
        view.isPortraitEnabled(),
        view.isIdentitySuspect(),
        view.getRevealFrom(),
        view.isHidden());
  }

  /** 대기 결정 한 건 — 대상 키에서 엔티티 식별자나 AniList 번호 중 실린 쪽을 꺼낸다. 교정값은 원문 그대로 나른다. */
  private Pending toPending(AdminActivityView command) {
    JsonNode targetKey = readJson(command.getTargetKey());
    return new Pending(
        command.getCommandId(),
        command.getCommandType(),
        targetKey.path("entity_id").stringValue(null),
        targetKey.path("cast_id").stringValue(null),
        command.getCorrection(),
        command.getReason(),
        command.getActorName(),
        command.getCreatedAt(),
        command.getLastDigestFailure());
  }

  /** 이름 행 배열 원문 → 이름 목록. 계약이 원소 키를 고정하므로 없는 칸은 {@code null}로 나르고 방어 판정을 두지 않는다. */
  private List<Name> names(String json) {
    List<Name> names = new ArrayList<>();
    for (JsonNode name : readJson(json)) {
      JsonNode revealEpisode = name.path("reveal_episode");
      names.add(
          new Name(
              name.path("surface").stringValue(null),
              revealEpisode.isIntegralNumber() ? revealEpisode.intValue() : null,
              name.path("is_real_name").booleanValue(false),
              name.path("mask_of").stringValue(null)));
    }
    return List.copyOf(names);
  }

  /** 문자열 배열 원문 → 목록. 숫자로 실린 번호도 글자로 읽는다. */
  private List<String> strings(String json) {
    List<String> values = new ArrayList<>();
    readJson(json).forEach(value -> values.add(value.asString()));
    return List.copyOf(values);
  }

  private JsonNode readJson(String json) {
    return json == null ? MissingNode.getInstance() : objectMapper.readTree(json);
  }

  /**
   * 계약이 명시로 던진 거절의 문면. 장애는 문면이 없어 {@code null}이다.
   *
   * <p>서버 오류 메시지의 메시지 필드를 먼저 읽는다 — 드라이버의 예외 문면에는 서버 언어를 따르는 머리(«ERROR: »)와 PL/pgSQL 위치 줄이 붙어, 머리말
   * 대조와 응답 문장을 둘 다 흐린다. 그 필드가 없으면 예외 문면의 첫 줄에서 머리를 걷는다.
   */
  private static String rejectionMessage(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        if (sqlException instanceof PSQLException psqlException) {
          ServerErrorMessage serverError = psqlException.getServerErrorMessage();
          if (serverError != null && serverError.getMessage() != null) {
            return serverError.getMessage();
          }
        }
        String message = sqlException.getMessage();
        if (message == null) {
          return "";
        }
        String firstLine = message.lines().findFirst().orElse("");
        return firstLine.startsWith(DRIVER_MESSAGE_PREFIX)
            ? firstLine.substring(DRIVER_MESSAGE_PREFIX.length())
            : firstLine;
      }
    }
    return null;
  }

  /** 머리말 뒤 사람이 읽는 문장 — 응답의 {@code detail}이 된다. */
  private static String sentence(String rejection, String prefix) {
    return rejection.substring(prefix.length()).trim();
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }
}
