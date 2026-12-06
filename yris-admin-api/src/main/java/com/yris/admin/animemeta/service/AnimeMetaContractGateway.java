package com.yris.admin.animemeta.service;

import com.yris.admin.animemeta.exception.AnimeMetaException;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.entity.SourceMappingView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.PendingSourceMappingRow;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository.EpisodeMetaRow;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.ContractViewSql;
import com.yris.admin.crossdb.guidegen.repository.SourceMappingViewRepository;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 이 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong>.
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}에, 함수 이름은 {@link
 * ContractFunctionSql}의 SQL 상수에 산다. 이 클래스가 아는 것은 그 상수의 이름뿐이라, 파이프라인이 계약을 개명해도 고칠 자리가 {@code
 * crossdb/guidegen/} 안이다.
 *
 * <p><strong>계약 호출 실패를 두 갈래로 가른다.</strong> plpgsql {@code RAISE EXCEPTION}은 SQLState {@code P0001}로
 * 오는데 그것은 「규칙이 갈렸다」라 재시도가 영영 실패한다. 연결·타임아웃은 「지금 안 된다」라 재시도가 곧 복구다. 문자열이 아니라 SQLState로 가르는 것은 계약 문면이
 * 바뀌어도 판정이 뒤집히지 않게 하기 위해서다 — 두 실패를 한 덩어리로 두면 어드민이 원인을 모른 채 무한 재시도한다.
 *
 * <p>조회마다 트랜잭션 매니저 이름을 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외
 * 없이</strong> 성공한다.
 */
@Service
public class AnimeMetaContractGateway {

  /** plpgsql {@code RAISE EXCEPTION}의 SQLState. 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  private final JdbcClient guideGenJdbcClient;
  private final AnimeMetaViewRepository animeMetaViewRepository;
  private final SourceMappingViewRepository sourceMappingViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final ObjectMapper objectMapper;

  public AnimeMetaContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      AnimeMetaViewRepository animeMetaViewRepository,
      SourceMappingViewRepository sourceMappingViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.animeMetaViewRepository = animeMetaViewRepository;
    this.sourceMappingViewRepository = sourceMappingViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 작품 대표 행 — 제목 4축과 한국어 수집 방식·미확보 여부.
   *
   * @return 파이프라인이 그 작품을 한 번도 수집하지 않았으면 비어 있다. 그것은 오류가 아니라 정상 상태이고, 그때도 작품 한국어 제목 교정은 열려 있다
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<AnimeMetaView> findAnimeRow(long animeId) {
    return animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(animeId);
  }

  /** 회차 행 전량 — 통산 회차 오름차순. 회차 축이 비면 빈 목록이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<EpisodeMetaRow> findEpisodeRows(long animeId) {
    return animeMetaViewRepository.findEpisodeRows(animeId);
  }

  /** 소스 매핑 행 전량 — 붙은 것과 검수 필요를 함께, 소스·소스측 키 순. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<SourceMappingView> findSourceMappings(long animeId) {
    return sourceMappingViewRepository.findByAnimeIdOrderBySourceAscSourceKeyAsc(animeId);
  }

  /** 아직 회차에 붙지 못한 소스 항목 수 — 잔량 지표가 세는 쪽이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public long countUnresolvedSourceMappings(long animeId) {
    return sourceMappingViewRepository.countByAnimeIdAndMappingState(
        animeId, ContractViewSql.SOURCE_MAPPING_REVIEW_REQUIRED);
  }

  /** 그 소스 항목이 계약 표면에 있는가 — 확정 요청의 부재 판정이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public boolean hasSourceMapping(long animeId, String source, String sourceKey) {
    return sourceMappingViewRepository.existsByAnimeIdAndSourceAndSourceKey(
        animeId, source, sourceKey);
  }

  /**
   * 소화를 기다리는 확정 명령 전량 — 소스 매핑 목록에 접어 넣을 대기 표시다.
   *
   * <p>목록과 <strong>같은 요청 안에서</strong> 읽는다. 대기 여부를 별도 조회로 두면 두 응답의 시점이 어긋나 「목록엔 대기인데 카드엔 없음」이 생기고, 그
   * 틈이 곧 같은 행을 두 번 확정하는 경로다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<PendingSourceMappingRow> findPendingSourceMappingCommands(long animeId) {
    return adminActivityViewRepository.findOpenSourceMappingCommands(animeId);
  }

  /**
   * 제목 한 칸을 사람 권위 값으로 확정한다 — <strong>즉시 반영</strong>이고 잡을 띄우지 않는다.
   *
   * <p>이 호출이 성공하면 그 칸에 수기 유래 표지가 찍혀 이후 재수집이 덮지 못한다. 서빙 쓰기보다 <strong>먼저</strong> 부르는 이유가 그것이다 — 반대로
   * 하면 서빙에만 남은 값에 수기 표지가 없어 다음 메타 게시가 옛 값으로 되돌린다.
   *
   * @param field 계약이 받는 칸 이름 — {@link ContractFunctionSql#FIELD_TITLE_KO} 계열 상수
   * @param episodeOrdinal 회차 제목 교정일 때의 통산 회차. 작품 제목 교정에서는 {@code null}이다
   * @throws AnimeMetaException 계약이 검증 사유로 거부하면 {@code contract-rejected}, 장애면 {@code
   *     upstream-unavailable}
   */
  public void correctTitle(
      long animeId, String field, String value, Integer episodeOrdinal, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("field", field);
    parameters.put("value", value);
    parameters.put("episodeOrdinal", episodeOrdinal);
    parameters.put("actorName", actorName);
    call(ContractFunctionSql.CORRECT_ANIME_META, parameters);
  }

  /**
   * 소스 항목의 통산 회차를 확정하는 명령을 적재한다 — <strong>즉시 반영이 아니다</strong>.
   *
   * <p>다음 증분 잡이 명령 소화 모드로 읽어 처리한다. 수리 지침을 싣지 않는 것은 계약이 값 교정 유형에 그것을 금지하기 때문이고, 적재 사유도 싣지 않는다 — 화면에
   * 그 입력이 없다(자유 서식 감사 값이라 없어도 계약이 성립한다).
   *
   * @throws AnimeMetaException 계약이 거부하면 {@code contract-rejected}, 장애면 {@code upstream-unavailable}
   */
  public void enqueueSourceMappingCorrect(
      long animeId, String source, String sourceKey, int episodeOrdinal, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("commandType", ContractFunctionSql.SOURCE_MAPPING_CORRECT);
    parameters.put(
        "targetKey",
        writeJson(Map.of("anime_id", animeId, "source", source, "source_key", sourceKey)));
    parameters.put("correction", writeJson(Map.of("ordinal", episodeOrdinal)));
    parameters.put("reason", null);
    parameters.put("actorName", actorName);
    parameters.put("instruction", null);
    call(ContractFunctionSql.ENQUEUE_REVIEW_COMMAND, parameters);
  }

  /** 함수 호출 한 번. 반환값은 성공 표시라 읽고 버린다 — 계약이 실패를 예외로만 말한다. */
  private void call(String sql, Map<String, Object> parameters) {
    try {
      guideGenJdbcClient.sql(sql).params(parameters).query(String.class).single();
    } catch (DataAccessException exception) {
      if (isContractRejection(exception)) {
        throw AnimeMetaException.contractRejected(rootMessage(exception));
      }
      throw AnimeMetaException.upstreamUnavailable(rootMessage(exception));
    }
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

  private String writeJson(Object value) {
    return objectMapper.writeValueAsString(value);
  }
}
