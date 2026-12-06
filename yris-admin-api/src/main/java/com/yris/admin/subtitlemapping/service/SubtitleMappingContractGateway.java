package com.yris.admin.subtitlemapping.service;

import com.yris.admin.crossdb.guidegen.entity.AnimeSeasonAxisView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleAbsenceQueueView;
import com.yris.admin.crossdb.guidegen.entity.SubtitleMappingView;
import com.yris.admin.crossdb.guidegen.repository.AnimeSeasonAxisViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleAbsenceQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.SubtitleMappingViewRepository;
import com.yris.admin.subtitlemapping.exception.SubtitleMappingException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 자막 매핑 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong>.
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}에, 함수 이름은 {@link
 * ContractFunctionSql}의 SQL 상수에 산다({@code GlossaryContractGateway} 전례).
 *
 * <p><strong>계약 호출 실패를 두 갈래로 가른다.</strong> plpgsql {@code RAISE EXCEPTION}은 SQLState {@code P0001}로
 * 오는데 그것은 「규칙이 갈렸다」라 재시도가 영영 실패한다. 연결·타임아웃은 「지금 안 된다」라 재시도가 곧 복구다. 문자열이 아니라 SQLState로 가르는 것은 계약 문면이
 * 바뀌어도 판정이 뒤집히지 않게 하기 위해서다.
 *
 * <p>조회마다 트랜잭션 매니저 이름을 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외
 * 없이</strong> 성공한다.
 */
@Service
public class SubtitleMappingContractGateway {

  /** plpgsql {@code RAISE EXCEPTION}의 SQLState. 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  /**
   * 수기 매핑의 소스 키 — <strong>회차 고정</strong>이다(ARCH §6 D-8, 형식 확정은 SPEC §2).
   *
   * <p>계약의 업서트 키가 (작품, 소스, 소스 키)라, 키를 회차에 고정해야 다른 주소로의 재매핑이 같은 행을 갈아 끼운다. 생략하면 주소 자체가 키가 되어 재매핑마다 새
   * 행이 쌓인다. 대가는 회차당 수기 주소 하나 — PRD 요구와 일치한다(손실 아님).
   */
  private static final String MANUAL_SOURCE_KEY_FORMAT = "manual:%d";

  private final JdbcClient guideGenJdbcClient;
  private final OnboardingRegistrationViewRepository registrationViewRepository;
  private final AnimeSeasonAxisViewRepository seasonAxisViewRepository;
  private final SubtitleMappingViewRepository mappingViewRepository;
  private final SubtitleAbsenceQueueViewRepository absenceQueueViewRepository;

  public SubtitleMappingContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      OnboardingRegistrationViewRepository registrationViewRepository,
      AnimeSeasonAxisViewRepository seasonAxisViewRepository,
      SubtitleMappingViewRepository mappingViewRepository,
      SubtitleAbsenceQueueViewRepository absenceQueueViewRepository) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.registrationViewRepository = registrationViewRepository;
    this.seasonAxisViewRepository = seasonAxisViewRepository;
    this.mappingViewRepository = mappingViewRepository;
    this.absenceQueueViewRepository = absenceQueueViewRepository;
  }

  /** 그 작품이 등록 표면에 있는가 — 404(없는 작품)와 빈 축 200(미처리)을 가르는 판정이다(ARCH §4). */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public boolean isRegistered(long animeId) {
    return registrationViewRepository.existsById(animeId);
  }

  /** 시즌 묶음 전량 — 통산 구간 시작 오름차순. 회차 축 합집합의 재료다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<AnimeSeasonAxisView> findSeasonAxis(long animeId) {
    return seasonAxisViewRepository.findByAnimeIdOrderByFirstOrdinalAsc(animeId);
  }

  /** 매핑 행 전량 — 소스·엔트리·파일 오름차순. 대표 파일 선정이 이 순서 위에 선다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<SubtitleMappingView> findMappings(long animeId) {
    return mappingViewRepository.findByAnimeIdOrderBySourceAscEntryAscFileAsc(animeId);
  }

  /** 부재 의심 행 전량 — 소스·통산 회차 오름차순. 모수가 이미 미확정분뿐이다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<SubtitleAbsenceQueueView> findAbsences(long animeId) {
    return absenceQueueViewRepository.findByAnimeIdOrderBySourceAscEpisodeOrdinalAsc(animeId);
  }

  /**
   * 회차에 자막 파일 주소를 직접 매단다 — <strong>즉시 쓰기</strong>이고, 성공 시 그 회차의 미확정 부재 후보가 함께 걷힌다.
   *
   * <p>소스 키를 항상 회차 고정 값으로 채운다({@link #MANUAL_SOURCE_KEY_FORMAT}) — 재매핑이 같은 행을 갈아 끼우는 멱등의 축이다.
   *
   * @throws com.yris.admin.subtitlemapping.exception.SubtitleMappingException 계약이 거부하면 {@code
   *     contract-rejected}(사유 원문을 {@code detail}로), 장애면 {@code upstream-unavailable}
   */
  public void mapSubtitleFile(long animeId, int episodeOrdinal, String fileUrl, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("episodeOrdinal", episodeOrdinal);
    parameters.put("fileUrl", fileUrl);
    parameters.put("sourceKey", MANUAL_SOURCE_KEY_FORMAT.formatted(episodeOrdinal));
    parameters.put("actorName", actorName);
    try {
      guideGenJdbcClient
          .sql(ContractFunctionSql.MAP_SUBTITLE_FILE)
          .params(parameters)
          .query(String.class)
          .single();
    } catch (DataAccessException exception) {
      if (isContractRejection(exception)) {
        throw SubtitleMappingException.contractRejected(rootMessage(exception));
      }
      throw SubtitleMappingException.upstreamUnavailable(rootMessage(exception));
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
}
