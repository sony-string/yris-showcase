package com.yris.admin.publish.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.crossdb.guidegen.entity.AnimeMetaView;
import com.yris.admin.crossdb.guidegen.entity.PromotionQueueView;
import com.yris.admin.crossdb.guidegen.entity.ReviewQueueView;
import com.yris.admin.crossdb.guidegen.entity.ViewVersionsView;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AnimeMetaViewRepository.EpisodeMetaRow;
import com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql;
import com.yris.admin.crossdb.guidegen.repository.ContractViewSql;
import com.yris.admin.crossdb.guidegen.repository.PromotionQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository.PublishedVersionRow;
import com.yris.admin.publish.exception.PublishException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 작품 게시 탭이 파이프라인 계약에 닿는 <strong>유일한 창구</strong>.
 *
 * <p>계약 표면 이름이 이 도메인 밖으로 나가지 않는다 — 뷰 이름은 읽기 전용 엔티티의 {@code @Table}에, 함수와 네이티브 조회는 {@code
 * crossdb/guidegen/repository}의 SQL 상수에 산다. 이 클래스가 아는 것은 그 상수의 이름뿐이라, 파이프라인이 계약을 개명해도 고칠 자리가 {@code
 * crossdb/guidegen/} 안이다({@code ContractSurfaceNamingTest}가 그 경계를 강제한다).
 *
 * <p><strong>계약 실패를 전부 502로 접는다.</strong> 형제 게이트웨이 둘이 SQLState로 «검증 거부»와 «장애»를 가르는 것과 다른 선택인데, 이유는
 * 이 슬라이스가 부르는 계약이 하나뿐이고 그 하나가 거부를 <strong>예외가 아니라 빈 반환</strong>으로 말하기 때문이다 — 전이 함수는 자격 미달 키를 조용히 빼고
 * 돌려준다. 그래서 여기서 잡히는 것은 연결·타임아웃·권한 같은 장애뿐이고, 그것을 4xx로 내리면 어드민이 자기 요청을 고치려 든다.
 *
 * <p><strong>4xx로 새지 않게 하는 것이 이 감싸기의 목적이다.</strong> {@code DataAccessException}을 그대로 흘리면 전역 어드바이스가
 * Spring 4xx 경로에서 {@code type}을 {@code invalid-request}로 덮을 수 있고(ARCH-FDH-146 §5.1 경고), 그러면 서버 장애가
 * «요청이 틀렸다»로 나간다.
 *
 * <p>조회마다 트랜잭션 매니저 이름을 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외
 * 없이</strong> 성공한다.
 */
@Service
public class PublishContractGateway {

  private final JdbcClient guideGenJdbcClient;
  private final AnimeMetaViewRepository animeMetaViewRepository;
  private final ReviewQueueViewRepository reviewQueueViewRepository;
  private final PromotionQueueViewRepository promotionQueueViewRepository;
  private final ViewVersionsViewRepository viewVersionsViewRepository;
  private final ObjectMapper objectMapper;

  public PublishContractGateway(
      @Qualifier("guideGenJdbcClient") JdbcClient guideGenJdbcClient,
      AnimeMetaViewRepository animeMetaViewRepository,
      ReviewQueueViewRepository reviewQueueViewRepository,
      PromotionQueueViewRepository promotionQueueViewRepository,
      ViewVersionsViewRepository viewVersionsViewRepository,
      ObjectMapper objectMapper) {
    this.guideGenJdbcClient = guideGenJdbcClient;
    this.animeMetaViewRepository = animeMetaViewRepository;
    this.reviewQueueViewRepository = reviewQueueViewRepository;
    this.promotionQueueViewRepository = promotionQueueViewRepository;
    this.viewVersionsViewRepository = viewVersionsViewRepository;
    this.objectMapper = objectMapper;
  }

  /**
   * 작품 제목 4축 — 메타 게시가 작품 제목을 채우는 재료다.
   *
   * @return 파이프라인이 그 작품을 한 번도 수집하지 않았으면 비어 있다. 오류가 아니라 정상 상태이고, 그때 적재할 회차도 0건이다
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<AnimeMetaView> findAnimeRow(long animeId) {
    return read(() -> animeMetaViewRepository.findByAnimeIdAndEpisodeOrdinalIsNull(animeId));
  }

  /** 회차 행 전량 — 통산 회차 오름차순. 이것이 메타 게시가 적재할 모수다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<EpisodeMetaRow> findEpisodeRows(long animeId) {
    return read(() -> animeMetaViewRepository.findEpisodeRows(animeId));
  }

  /**
   * 시즌 구간 전량 — 시즌 좌표 환산과 정합 검사 5종의 재료다(D-3).
   *
   * <p>엔티티가 아니라 네이티브 조회인 이유는 {@link SeasonAxisRow#season()}이 {@code NULL}일 수 있어 {@code @Id} 가정이
   * 성립하지 않기 때문이다. 그 {@code NULL} 묶음이 검사 ①이 봐야 하는 행이라 버릴 수도 없다.
   *
   * <p>{@code getObject}로 읽는 것이 그 {@code NULL}을 지키는 수단이다 — {@code getInt}는 {@code NULL}을 0으로 접어,
   * «시즌 미확보»가 «시즌 0»으로 둔갑한다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<SeasonAxisRow> findSeasonAxis(long animeId) {
    return read(
        () ->
            guideGenJdbcClient
                .sql(ContractViewSql.ANIME_SEASON_AXIS_SELECT)
                .param("animeId", animeId)
                .query(
                    (rs, rowNumber) ->
                        new SeasonAxisRow(
                            rs.getObject("season", Integer.class),
                            rs.getInt("episode_count"),
                            rs.getObject("first_in_season_no", Integer.class),
                            rs.getObject("last_in_season_no", Integer.class),
                            rs.getObject("first_ordinal", Integer.class),
                            rs.getObject("last_ordinal", Integer.class),
                            rs.getInt("season_fallback_count")))
                .list());
  }

  /** 한 경계의 활성 판 뷰 전량 — 표·지표·격리 안내가 이 한 목록에서 갈린다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<ReviewQueueView> findReviewQueue(long animeId, int boundaryN) {
    return read(() -> reviewQueueViewRepository.findByAnimeIdAndBoundaryN(animeId, boundaryN));
  }

  /** 그 작품 전체의 게시 중 뷰 수 — 「숨기면 사라질 게시본」의 건수(FR-13). */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public long countPublishedViews(long animeId) {
    return read(
        () ->
            reviewQueueViewRepository.countByAnimeIdAndStatus(
                animeId, ContractFunctionSql.STATUS_PUBLISHED));
  }

  /**
   * 그 작품에서 <strong>게시 중인 뷰의 최대 경계</strong> — 게시 상한이다(FR-11 · SD-2).
   *
   * <p>실행이 끝난 뒤 다시 센다. 방금 올린 건수를 더하는 식으로 구하지 않는 것은, 그 산식이 부분 실패에서 실제 상태와 갈리기 때문이다 — 다시 세면 어떤 실패가
   * 끼어들었든 저장소가 말하는 사실이 그대로 나온다.
   *
   * @return 게시 중인 뷰가 하나도 없으면 {@code null}
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Integer findPublishedCeiling(long animeId) {
    return read(
        () ->
            reviewQueueViewRepository.findMaxPublishedBoundary(
                animeId, ContractFunctionSql.STATUS_PUBLISHED));
  }

  /** 한 경계의 승격 대기 전량 — 언어를 가르지 않는다(SD-3). */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<PromotionQueueView> findPromotionQueue(long animeId, int boundaryN) {
    return read(() -> promotionQueueViewRepository.findByAnimeIdAndBoundaryN(animeId, boundaryN));
  }

  /** 한 경계에서 게시를 거친 판 전량 — 본문 없이, 늦게 나간 것부터. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<PublishedVersionRow> findPublishedVersions(long animeId, int boundaryN) {
    return read(() -> viewVersionsViewRepository.findPublishedVersions(animeId, boundaryN));
  }

  /** 대조 모달의 왼쪽 — 그 뷰에서 가장 늦게 나간 판. 한 번도 안 나갔으면 비어 있다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<ViewVersionsView> findLatestPublishedVersion(ViewKey viewKey) {
    return read(
        () ->
            viewVersionsViewRepository.findLatestPublished(
                viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType()));
  }

  /** 대조 모달의 오른쪽 — 지금 활성인 판. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<ViewVersionsView> findActiveVersion(ViewKey viewKey) {
    return read(
        () ->
            viewVersionsViewRepository.findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndActiveIsTrue(
                viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType()));
  }

  /**
   * 뷰 하나를 게시 상태로 마킹한다 — 게시본을 <strong>올린 뒤</strong>에만 부른다.
   *
   * <p>순서가 규약이다({@code cross-database.md} §4-4). 반대로 하면 «장부는 published인데 게시본이 없다»가 되어 사용자가 빈 화면을
   * 본다. 이 순서에서 프로세스가 죽으면 잔해는 «게시본은 있는데 approved»라 서빙이 깨지지 않고, 다음 실행이 멱등으로 따라잡는다.
   *
   * <p>키를 <strong>하나만</strong> 담아 부르는 이유는 실패 경계다 — 아이템과 1:1이 되어야 {@code failed[]}의 사유가 어느 아이템의 것인지
   * 정확해진다. 계약이 배열을 받지만 {@code published} 갈래는 전이한 것만 돌려주므로 결과는 같다.
   *
   * @return 전이한 행이 있으면 {@code true}. <strong>{@code false}는 거절</strong>이다 — 조회와 마킹 사이에 억제·판 교체가
   *     끼어들어 계약이 자격을 다시 확인하다 뺀 것이고, 예외가 아니라 빈 반환으로 오므로 세지 않으면 조용히 성공으로 기록된다
   */
  @Transactional("guideGenTransactionManager")
  public boolean markPublished(ViewKey viewKey, String actorName) {
    Map<String, Object> parameters = new LinkedHashMap<>();
    parameters.put("viewKeys", writeKeyArray(viewKey));
    parameters.put("targetStatus", ContractFunctionSql.STATUS_PUBLISHED);
    parameters.put("actorName", actorName);
    parameters.put("reason", null);
    Long transitioned =
        read(
            () ->
                guideGenJdbcClient
                    .sql(ContractFunctionSql.PROMOTE_VIEWS)
                    .params(parameters)
                    .query(Long.class)
                    .single());
    return transitioned != null && transitioned > 0;
  }

  /**
   * 계약 호출을 감싼다 — 실패는 전부 {@code contract-unavailable}이다.
   *
   * <p>{@code RuntimeException}이 아니라 {@code DataAccessException}만 잡는다. 그 밖의 실패는 우리 코드의 결함이고, 그것을
   * «계약이 안 된다»로 접으면 진단이 상류로 새 나간다.
   */
  private <T> T read(Supplier<T> call) {
    try {
      return call.get();
    } catch (DataAccessException exception) {
      throw PublishException.contractUnavailable(rootMessage(exception));
    }
  }

  /** 키 하나짜리 JSON 배열 — 계약이 받는 형태다. */
  private String writeKeyArray(ViewKey viewKey) {
    return objectMapper.writeValueAsString(
        List.of(
            Map.of(
                "anime_id", viewKey.animeId(),
                "boundary_n", viewKey.boundaryN(),
                "lang", viewKey.lang(),
                "block_type", viewKey.blockType())));
  }

  private static String rootMessage(Throwable throwable) {
    Throwable root = throwable;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    return root.getMessage();
  }

  /**
   * 한 시즌의 구간 한 줄 — 통산 회차와 시즌 내 번호의 대응을 <strong>구간으로</strong> 말한다.
   *
   * <p>계약이 회차별 시즌 좌표를 주지 않아(뷰 25종·함수 16종 전수 확인 — D-3) 이 구간에서 환산한다. 이 표면의 등급이 「참고」라 환산 결과를 그대로 믿지
   * 않고, 검사 5종을 통과한 작품만 적재한다.
   *
   * @param season 시즌 번호. <strong>{@code null}이면 시즌 보간에 실패한 회차 묶음</strong>이고 검사 ①이 그것을 본다
   * @param episodeCount 그 시즌에서 처리된 회차 수
   * @param firstInSeasonNo 시즌 내 번호의 시작. 시즌 미확정 묶음에서는 {@code null}이다
   * @param lastInSeasonNo 시즌 내 번호의 끝. 규칙은 같다
   * @param firstOrdinal 통산 회차 구간의 시작
   * @param lastOrdinal 통산 회차 구간의 끝
   * @param seasonFallbackCount 시즌 좌표를 못 얻은 회차 수. 0이 아니면 그 시즌 표기가 통산 구간으로만 성립한다 — 검사 ②가 본다
   */
  public record SeasonAxisRow(
      Integer season,
      int episodeCount,
      Integer firstInSeasonNo,
      Integer lastInSeasonNo,
      Integer firstOrdinal,
      Integer lastOrdinal,
      int seasonFallbackCount) {}
}
