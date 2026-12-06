package com.yris.admin.glossary.service;

import com.yris.admin.crossdb.guidegen.entity.AdminActivityView;
import com.yris.admin.crossdb.guidegen.entity.GlossaryManualTermView;
import com.yris.admin.crossdb.guidegen.entity.GlossaryView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.GlossaryManualTermViewRepository;
import com.yris.admin.crossdb.guidegen.repository.GlossaryViewRepository;
import com.yris.admin.glossary.exception.GlossaryException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * 이 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong>.
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}에, 함수 이름은 {@link
 * ContractFunctionSql}의 SQL 상수에 산다. 이 클래스가 아는 것은 그 상수의 이름뿐이라, 파이프라인이 계약을 개명해도 고칠 자리가 {@code
 * crossdb/guidegen/} 안이다.
 *
 * <p><strong>계약 호출 실패를 두 갈래로 가른다.</strong> plpgsql {@code RAISE EXCEPTION}은 SQLState {@code P0001}로
 * 오는데 그것은 「규칙이 갈렸다」라 재시도가 영영 실패한다. 연결·타임아웃은 「지금 안 된다」라 재시도가 곧 복구다. 문자열이 아니라 SQLState로 가르는 것은 계약 문면이
 * 바뀌어도 판정이 뒤집히지 않게 하기 위해서다.
 *
 * <p>조회마다 트랜잭션 매니저 이름을 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외
 * 없이</strong> 성공한다.
 */
@Service
public class GlossaryContractGateway {

  /** plpgsql {@code RAISE EXCEPTION}의 SQLState. 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /** 표기 교정 명령의 대상 키가 담는 엔티티 식별자 칸. */
  private static final String TARGET_KEY_ENTITY_ID = "entity_id";

  /** 표기 교정 명령의 대상 키가 담는 언어 칸. */
  private static final String TARGET_KEY_LANG = "lang";

  /** 표기 교정 명령의 교정값이 담는 한국어 표기 칸 — 「적재한 후 값」이 사는 자리다. */
  private static final String CORRECTION_DISPLAY_KO = "display_ko";

  private final JdbcClient guideGenJdbcClient;
  private final GlossaryViewRepository glossaryViewRepository;
  private final GlossaryManualTermViewRepository glossaryManualTermViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final ObjectMapper objectMapper;

  public GlossaryContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      GlossaryViewRepository glossaryViewRepository,
      GlossaryManualTermViewRepository glossaryManualTermViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.glossaryViewRepository = glossaryViewRepository;
    this.glossaryManualTermViewRepository = glossaryManualTermViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.objectMapper = objectMapper;
  }

  /** 등재 행 전량 — 노출 빈도 내림차순, 동률은 엔티티 식별자. 등재가 0건인 작품은 빈 목록이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<GlossaryView> findEntries(long animeId) {
    return glossaryViewRepository.findByAnimeIdOrderByExposureCountDescEntityIdAsc(animeId);
  }

  /** 그 등재가 계약 표면에 있는가 — 쓰기 3종의 부재 판정이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public boolean hasEntry(long animeId, String entityId) {
    return glossaryViewRepository.existsByAnimeIdAndEntityId(animeId, entityId);
  }

  /** 수기 사전 행 전량 — 최종 시각 내림차순, 동률은 정규화 표면. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<GlossaryManualTermView> findManualTerms(long animeId) {
    return glossaryManualTermViewRepository.findByAnimeIdOrderByUpdatedAtDescSurfaceKeyAsc(animeId);
  }

  /** 그 원 표면의 수기 사전 등재가 있는가 — 철회의 부재 판정이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public boolean hasManualTerm(long animeId, String surfaceEn) {
    return glossaryManualTermViewRepository.existsByAnimeIdAndSurfaceEn(animeId, surfaceEn);
  }

  /**
   * 소화를 기다리는 표기 교정 명령 전량 — 등재 목록에 접어 넣을 대기 표시이자 중복 검사·회수의 재료다.
   *
   * <p>목록과 <strong>같은 요청 안에서</strong>, 그 작품 것을 <strong>한 번만</strong> 읽는다. 행마다 조회하면 전량 응답의 전제가 조용히
   * 깨지고, 대기 여부를 별도 조회로 두면 두 응답의 시점이 어긋나 「목록엔 대기인데 행에는 없음」이 생긴다.
   *
   * <p>대상 키에 엔티티 식별자가 없는 명령은 목록에서 뺀다. 계약이 이 유형의 대상 키 형태를 강제하므로 정상 경로에서는 생기지 않지만, 그 한 건 때문에 목록 전체가
   * 죽지 않는 것이 이 조회의 규율이다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<PendingCorrection> findOpenCorrections(long animeId) {
    return adminActivityViewRepository
        .findByAnimeIdAndCommandTypeAndActivityStateOrderByCreatedAtDesc(
            animeId, ContractFunctionSql.GLOSSARY_CORRECT, AdminActivityView.STATE_OPEN)
        .stream()
        .map(this::toPendingCorrection)
        .filter(pending -> pending.entityId() != null)
        .toList();
  }

  /**
   * 한국어 표기 교정 명령을 적재한다 — <strong>즉시 반영이 아니다</strong>.
   *
   * <p>다음 증분 잡이 명령 소화 모드로 읽어 그 등재의 표기를 갱신하고, 그 작품의 전 뷰 재물질화를 남긴다. 수리 지침을 싣지 않는 것은 계약이 값 교정 유형에 그것을
   * 금지하기 때문이고, 적재 사유도 싣지 않는다 — 화면에 그 입력이 없다.
   *
   * @throws GlossaryException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void enqueueGlossaryCorrect(
      long animeId, String entityId, String displayKo, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", ContractFunctionSql.GLOSSARY_CORRECT);
    parameters.put(
        "targetKey",
        writeJson(
            Map.of(TARGET_KEY_ENTITY_ID, entityId, TARGET_KEY_LANG, ContractFunctionSql.LANG_KO)));
    parameters.put("correction", writeJson(Map.of(CORRECTION_DISPLAY_KO, displayKo)));
    parameters.put("reason", null);
    parameters.put("actorName", actorName);
    parameters.put("instruction", null);
    call(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND, parameters);
  }

  /**
   * 미소화 명령 한 건을 회수한다 — 물리 삭제가 아니라 취소 스탬프다.
   *
   * <p>사유를 싣지 않는다. 회수는 그 행에서 「대기를 푼다」는 한 가지 뜻뿐이라 화면에 사유 입력이 없다.
   *
   * @throws GlossaryException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void cancelCorrection(UUID commandId, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandId", commandId);
    parameters.put("reason", null);
    parameters.put("actorName", actorName);
    call(ContractFunctionSql.CANCEL_REVIEW_COMMAND, parameters);
  }

  /**
   * 등재를 철회한다 — <strong>즉시 반영</strong>이고 행은 목록에 남는다.
   *
   * <p>재철회도 성공이다. 계약이 최초 스탬프를 유지한 채 참을 돌려주므로 부르는 쪽이 「이미 철회됨」을 따로 가르지 않는다.
   *
   * @throws GlossaryException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void withdrawEntry(long animeId, String entityId, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("entityId", entityId);
    parameters.put("actorName", actorName);
    parameters.put("reason", reason);
    call(ContractFunctionSql.WITHDRAW_GLOSSARY_ENTRY, parameters);
  }

  /**
   * 수기 사전에 표면 하나를 등재한다 — 신규·교정·철회 해제가 모두 이 호출이다.
   *
   * @throws GlossaryException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void registerManualTerm(
      long animeId, String surfaceEn, String displayKo, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("surfaceEn", surfaceEn);
    parameters.put("displayKo", displayKo);
    parameters.put("actorName", actorName);
    call(ContractFunctionSql.REGISTER_MANUAL_TERM, parameters);
  }

  /**
   * 수기 사전 등재를 철회한다 — 행은 남고 철회 스탬프만 붙는다.
   *
   * @throws GlossaryException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void withdrawManualTerm(long animeId, String surfaceEn, String reason, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("surfaceEn", surfaceEn);
    parameters.put("actorName", actorName);
    parameters.put("reason", reason);
    call(ContractFunctionSql.WITHDRAW_MANUAL_TERM, parameters);
  }

  /** 함수 호출 한 번. 반환값은 성공 표시라 읽고 버린다 — 계약이 실패를 예외로만 말한다. */
  private void call(String sql, Map<String, Object> parameters) {
    try {
      guideGenJdbcClient.sql(sql).params(parameters).query(String.class).single();
    } catch (DataAccessException exception) {
      if (isContractRejection(exception)) {
        throw GlossaryException.contractRejected(rootMessage(exception));
      }
      throw GlossaryException.upstreamUnavailable(rootMessage(exception));
    }
  }

  /**
   * 명령 한 건에서 목록이 쓰는 세 값을 꺼낸다.
   *
   * <p>대상 키와 교정값이 {@code jsonb} 원문이라 여기서 푼다. 형태 강제는 계약이 하므로 방어 판정을 두지 않고, 없는 칸은 {@code null}로 나른다 —
   * 없는 값을 빈 문자열로 위장하면 「표기를 확보하지 못했다」와 구분되지 않는다.
   */
  private PendingCorrection toPendingCorrection(AdminActivityView command) {
    return new PendingCorrection(
        command.getCommandId(),
        textOrNull(readJson(command.getTargetKey()).path(TARGET_KEY_ENTITY_ID)),
        textOrNull(readJson(command.getCorrection()).path(CORRECTION_DISPLAY_KO)));
  }

  /**
   * 드라이버가 실은 SQLState로 가른다.
   *
   * <p>메시지 문자열로 가르지 않는 것은 계약 문면이 바뀌면 판정이 조용히 뒤집히기 때문이다. SQLState는 PostgreSQL이 정한 값이라 그 위험이 없다.
   */
  private static boolean isContractRejection(Throwable throwable) {
    for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException
          && RAISE_EXCEPTION_SQL_STATE.equals(sqlException.getSQLState())) {
        return true;
      }
    }
    return false;
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  private static String textOrNull(JsonNode node) {
    return node.isTextual() ? node.stringValue() : null;
  }

  private JsonNode readJson(String json) {
    return json == null ? MissingNode.getInstance() : objectMapper.readTree(json);
  }

  private String writeJson(Object value) {
    return objectMapper.writeValueAsString(value);
  }

  /**
   * 소화를 기다리는 표기 교정 한 건.
   *
   * <p>세 값이 각각 다른 소비자를 가진다 — 명령 번호는 회수가, 엔티티 식별자는 목록 짝짓기와 중복 검사가, 교정값은 「적재한 후 값」 표시가 쓴다.
   *
   * @param commandId 명령 번호. 회수가 계약에 넘기는 유일한 지목 값이다
   * @param entityId 교정 대상 등재. 계약이 대상 키 형태를 강제하므로 정상 경로에서는 늘 실린다
   * @param displayKo 적재해 둔 한국어 표기 — 소화되면 이 값이 그 등재의 표기가 된다
   */
  public record PendingCorrection(UUID commandId, String entityId, String displayKo) {}
}
