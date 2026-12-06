package com.yris.admin.anime.service;

import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SubtitleBasis;
import com.yris.admin.crossdb.core.repository.AnimeRepository;
import com.yris.admin.crossdb.guidegen.entity.EpisodePlotBasisView;
import com.yris.admin.crossdb.guidegen.entity.OnboardingRegistrationView;
import com.yris.admin.crossdb.guidegen.repository.AnimeJobProgressViewRepository;
import com.yris.admin.crossdb.guidegen.repository.EpisodePlotBasisViewRepository;
import com.yris.admin.crossdb.guidegen.repository.OnboardingRegistrationViewRepository;
import java.io.Serial;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 파이프라인 등록 설정에 닿는 <strong>유일한 창구</strong>(ARCH §6 D-1).
 *
 * <p>계약 표면 이름(함수 2개·뷰 2개)이 이 클래스와 {@code crossdb/guidegen/} 밖으로 나가지 않는다. 봉쇄 장치가 한 곳이 아닌 이유는 뷰 읽기가
 * 읽기 전용 엔티티라 뷰 이름이 {@code @Table}에 박히기 때문이다 — 패키지 축·ArchUnit·DB GRANT 셋이 함께 막는다.
 *
 * <p><strong>접근 수단이 둘로 갈린다</strong>({@code cross-database.md} §5-2): 뷰는 읽기 전용 엔티티, 함수는 {@code
 * guideGenJdbcClient}다. 함수는 엔티티로 표현되지 않고, raw 테이블은 GRANT가 없어 매핑 시도 자체가 권한 오류다.
 *
 * <p><strong>계약 호출 실패를 두 갈래로 가른다.</strong> plpgsql {@code RAISE EXCEPTION}은 SQLState {@code P0001}로
 * 오는데, 그것은 «규칙이 갈렸다»라 재시도가 영영 실패한다. 연결·타임아웃은 «지금 안 된다»라 재시도가 곧 복구다. 두 실패를 한 덩어리로 두면 어드민이 원인을 모른 채
 * 무한 재시도한다(ARCH §5).
 */
@Service
public class OnboardingContractGateway {

  /** plpgsql {@code RAISE EXCEPTION}의 SQLState. 계약이 검증 사유로 거부했다는 뜻이다. */
  private static final String RAISE_EXCEPTION_SQL_STATE = "P0001";

  private final JdbcClient guideGenJdbcClient;
  private final OnboardingRegistrationViewRepository registrationViewRepository;
  private final AnimeJobProgressViewRepository jobProgressViewRepository;
  private final EpisodePlotBasisViewRepository episodePlotBasisViewRepository;
  private final AnimeRepository animeRepository;
  private final ObjectMapper objectMapper;

  public OnboardingContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      OnboardingRegistrationViewRepository registrationViewRepository,
      AnimeJobProgressViewRepository jobProgressViewRepository,
      EpisodePlotBasisViewRepository episodePlotBasisViewRepository,
      AnimeRepository animeRepository,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.registrationViewRepository = registrationViewRepository;
    this.jobProgressViewRepository = jobProgressViewRepository;
    this.episodePlotBasisViewRepository = episodePlotBasisViewRepository;
    this.animeRepository = animeRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 등록·재등록. 계약이 전체 덮어쓰기라 두 경로가 같은 호출이다.
   *
   * <p>예외가 자막 보충과 회차 지정이다 — 둘 다 비어 있으면 SQL {@code NULL}로 넘기고 계약이 저장값을 유지한다. 회차 지정은 계약 표기 {@code
   * {"ordinals": [...], "from": n}}로 옮긴다(이 경계가 API의 {@code fromOrdinal}을 그 이름으로 바꾼다).
   *
   * @throws ContractRejectedException 계약이 검증 사유로 거부했을 때 — 재시도가 무의미하다
   * @throws ContractUnavailableException 연결·타임아웃 등 장애일 때 — 재시도가 복구다
   */
  public void register(long animeId, AnimeRegistrationCommand command) {
    call(
        """
        SELECT contract.register_onboarding_config(
                 :animeId, :wikiEntrypoint, :blockSelection::text[], :anilistMediaIds::jsonb,
                 :tmdbSeriesId, :sourceToggles::jsonb, :musicSource, :actorName,
                 :useSubtitle::boolean, :subtitleBasis::jsonb)
        """,
        parameters(animeId, command));
  }

  /**
   * 철회 — 행 삭제가 아니라 표시다. 이미 철회된 작품을 다시 물러도 최초 스탬프를 유지한 채 성공한다(멱등).
   *
   * <p>사유를 넘기지 않는다. 계약상 자유 서식 감사 값이고 화면에 그 입력이 없다.
   */
  public void withdraw(long animeId, String actorName) {
    call(
        "SELECT contract.withdraw_onboarding_config(:animeId, NULL, :actorName)",
        new LinkedHashMap<>(Map.of("animeId", animeId, "actorName", actorName)));
  }

  /**
   * 중복 판정의 모수 — <strong>철회되지 않은</strong> 등록 설정 전량.
   *
   * <p>철회분을 빼는 것이 이 스토리의 주 시나리오를 여는 조건이다: 오등록을 지우고 같은 식별자로 다시 올리기(SPEC 케이스 14). 세면 그 경로가 잠긴다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<OnboardingRegistrationView> findActiveRegistrations() {
    return registrationViewRepository.findByWithdrawnFalse();
  }

  /**
   * 철회하지 않은 등록 설정의 TMDB 식별자 — 같이보기 연결 화면이 어긋남을 표시만 한다(FDH-230 SD-6).
   *
   * @return 등록이 없거나 철회됐거나 TMDB 식별자가 비어 있으면 비어 있다
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<Long> findActiveRegistrationTmdbId(long animeId) {
    return registrationViewRepository
        .findById(animeId)
        .filter(view -> !view.isWithdrawn())
        .map(OnboardingRegistrationView::getTmdbSeriesId);
  }

  /**
   * 회차별 줄거리 원천 — 등록 설정과 회차 축을 읽기 전용 트랜잭션 하나에서 읽는다.
   *
   * <p>격리 수준이 기본값(READ COMMITTED)이라 두 조회가 같은 시점을 보지는 않는다. 그 사이에 회차가 늘어 시작점이 목록 안으로 들어와도 화면이 지정 값을
   * 그때의 목록 기준으로 다시 정규화하므로 칸과 지정이 어긋나지 않는다.
   *
   * @return 등록 설정이 없거나 철회됐으면 등록 설정이 {@code null}이고 회차도 비어 있다 — 그릴 회차 목록이 없다
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public PlotBasisSnapshot readPlotBasis(long animeId) {
    OnboardingRegistrationView registration =
        registrationViewRepository
            .findById(animeId)
            .filter(view -> !view.isWithdrawn())
            .orElse(null);
    if (registration == null) {
      return new PlotBasisSnapshot(null, List.of());
    }
    return new PlotBasisSnapshot(
        registration,
        episodePlotBasisViewRepository.findByAnimeIdOrderByEpisodeOrdinalAsc(animeId));
  }

  /** 철회분까지 포함해 행이 있는가 — 삭제 경로가 철회 호출을 건너뛸지 판정한다(철회 계약은 행이 없으면 거부한다). */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public boolean hasRegistration(long animeId) {
    return registrationViewRepository.existsById(animeId);
  }

  /**
   * 잡 실행 이력이 있는가.
   *
   * <p>뷰가 잡을 작품별로 묶어 만들어지므로 <strong>행의 존재가 곧 이력 있음</strong>이다 — 잡을 한 번도 돌리지 않은 작품은 행 자체가 없다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public boolean hasJobHistory(long animeId) {
    return jobProgressViewRepository.existsById(animeId);
  }

  /**
   * 미완성 등록 — 작품 행은 있는데 등록 설정이 없는 작품.
   *
   * <p>{@code cross-database.md} §4-4 규칙 5(<em>"잔해를 세는 조회를 남긴다"</em>)의 이행분이다. 두 논리 DB에 걸쳐 있어 한 쿼리로
   * 볼 수 없으므로 양쪽 식별자 목록을 맞춰 본다. 이 조회가 없으면 계약 호출이 실패해 남은 행이 <strong>조용히</strong> 쌓인다.
   *
   * <p>트랜잭션 경계를 걸지 않는다 — 두 논리 DB를 읽으므로 어느 한쪽 매니저에 묶으면 나머지 한쪽이 그 경계 밖에서 도는 <strong>거짓 신호</strong>만
   * 남는다. 각 리포지토리가 자기 매니저로 자기 경계를 연다.
   */
  public List<Long> findIncompleteRegistrationAnimeIds() {
    Set<Long> registered = Set.copyOf(registrationViewRepository.findAllAnimeIds());
    return animeRepository.findAllIds().stream().filter(id -> !registered.contains(id)).toList();
  }

  private Map<String, Object> parameters(long animeId, AnimeRegistrationCommand command) {
    Map<String, Object> parameters = new HashMap<>();
    parameters.put("animeId", animeId);
    parameters.put("wikiEntrypoint", command.wikiEntrypoint().trim());
    parameters.put("blockSelection", postgresTextArray(command.blockSelection()));
    parameters.put("anilistMediaIds", anilistMediaIdsJson(command.anilistMediaIds()));
    parameters.put("tmdbSeriesId", command.tmdbSeriesId());
    parameters.put("sourceToggles", sourceTogglesJson(command.sourceToggles()));
    parameters.put("musicSource", command.musicSource());
    parameters.put("actorName", command.actorName());
    parameters.put("useSubtitle", command.useSubtitle());
    parameters.put("subtitleBasis", subtitleBasisJson(command.subtitleBasis()));
    return parameters;
  }

  private void call(String sql, Map<String, Object> parameters) {
    try {
      guideGenJdbcClient.sql(sql).params(parameters).query(Boolean.class).single();
    } catch (DataAccessException exception) {
      if (isContractRejection(exception)) {
        throw new ContractRejectedException(rootMessage(exception), exception);
      }
      throw new ContractUnavailableException(rootMessage(exception), exception);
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

  /**
   * {@code TEXT[]} 바인딩 — 배열 리터럴 문자열로 넘기고 SQL에서 캐스팅한다.
   *
   * <p>드라이버가 {@code String[]}의 SQL 타입을 추론하지 못해 {@code setObject}가 그대로는 실패한다. 커넥션을 열어 {@code
   * createArrayOf}를 부르는 길도 있지만, 그러자고 {@code JdbcClient}를 버리고 커넥션 콜백으로 내려갈 이유가 없다.
   */
  private static String postgresTextArray(List<String> values) {
    StringBuilder literal = new StringBuilder("{");
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) {
        literal.append(',');
      }
      literal
          .append('"')
          .append(values.get(index).replace("\\", "\\\\").replace("\"", "\\\""))
          .append('"');
    }
    return literal.append('}').toString();
  }

  /** 계약의 키 이름은 {@code media_id}다 — 이 경계가 API의 {@code mediaId}를 그 이름으로 옮긴다. */
  private String anilistMediaIdsJson(List<AnilistMediaId> anilistMediaIds) {
    List<Map<String, Integer>> entries =
        anilistMediaIds.stream()
            .map(entry -> Map.of("season", entry.season(), "media_id", entry.mediaId()))
            .toList();
    return writeJson(entries);
  }

  /** 계약의 키 이름은 {@code anilist_image}다. 값이 없으면 {@code NULL} — 계약이 빈 객체로 접는다. */
  private String sourceTogglesJson(SourceToggles sourceToggles) {
    if (sourceToggles == null) {
      return null;
    }
    Map<String, Boolean> toggles = new LinkedHashMap<>();
    if (sourceToggles.subs() != null) {
      toggles.put("subs", sourceToggles.subs());
    }
    if (sourceToggles.anilistImage() != null) {
      toggles.put("anilist_image", sourceToggles.anilistImage());
    }
    return writeJson(toggles);
  }

  /** 회차 목록이 비어 있으면(없으면) 빈 배열이다 — 객체를 보내면 계약이 두 칸을 통째로 바꾸므로 «목록 없음»은 «지정 없음»이다. */
  private String subtitleBasisJson(SubtitleBasis subtitleBasis) {
    if (subtitleBasis == null) {
      return null;
    }
    Map<String, Object> basis = new LinkedHashMap<>();
    basis.put("ordinals", subtitleBasis.ordinals() == null ? List.of() : subtitleBasis.ordinals());
    basis.put("from", subtitleBasis.fromOrdinal());
    return writeJson(basis);
  }

  private String writeJson(Object value) {
    return objectMapper.writeValueAsString(value);
  }

  /**
   * 회차별 줄거리 원천의 재료 — 철회되지 않은 등록 설정과 그 작품의 회차 축.
   *
   * @param registration 철회되지 않은 등록 설정. 없으면 {@code null}
   * @param episodes 회차 축 전량(통산 회차 오름차순)
   */
  public record PlotBasisSnapshot(
      OnboardingRegistrationView registration, List<EpisodePlotBasisView> episodes) {}

  /** 계약이 검증 사유로 거부했다 — 재시도가 영영 실패한다. */
  public static class ContractRejectedException extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;

    public ContractRejectedException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  /** 계약 호출이 장애로 실패했다 — 재시도가 복구다. */
  public static class ContractUnavailableException extends RuntimeException {
    @Serial private static final long serialVersionUID = 1L;

    public ContractUnavailableException(String message, Throwable cause) {
      super(message, cause);
    }
  }
}
