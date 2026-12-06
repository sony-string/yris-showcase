package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.EnrichmentQueueView;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 보강 후보 표면을 읽는 자리. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 근거는 {@link
 * RegisteredAnimeViewRepository} 참조. 읽기 전용 뷰에 {@code save}·{@code delete}가 열리면 안 된다.
 *
 * <p>목록은 네이티브 조회 + {@code countQuery}다. {@code LIMIT}·{@code OFFSET}을 손으로 붙이지 않는 이유는 대시보드 목록과 같다 —
 * 페이지 번호를 오프셋으로 옮기는 셈과 건수를 세는 호출이 각자 살면 「건수는 47인데 3페이지가 비었다」 같은 형태로만 드러난다. 정렬은 SQL이 고정하므로 정렬 없는 페이지
 * 요청만 넘긴다.
 *
 * <p>단건 조회는 파생 조회다 — 판정 적재의 실존·작품 일치 검사가 쓰는 자리라 좁히기가 두 값뿐이다.
 */
public interface EnrichmentQueueViewRepository extends Repository<EnrichmentQueueView, UUID> {

  /**
   * 대기 후보 한 페이지 — 좁히기 4축을 걸고 창 자르기와 필터 결과 건수를 <strong>Spring Data가 함께</strong> 낸다.
   *
   * @param animeId 대상 작품
   * @param episodeFrom 회차 하한(포함). {@code null}이면 걸지 않는다
   * @param episodeTo 회차 상한(포함). {@code null}이면 걸지 않는다
   * @param blockType 블록 종류. {@code null}이면 걸지 않는다. 닫힌 목록으로 검증하지 않으므로 미지값은 0건으로 도착한다
   * @param failedCondition 미통과 조건 슬러그 한 값. {@code null}이면 걸지 않는다
   * @param pageable 0부터 세는 페이지 요청. 범위를 넘어서면 내용이 빈 페이지가 오고 그것도 정상 응답이다
   */
  @Query(
      value =
          ContractViewSql.ENRICHMENT_QUEUE_SELECT
              + ContractViewSql.ENRICHMENT_QUEUE_FILTER
              + ContractViewSql.ENRICHMENT_QUEUE_ORDER,
      countQuery = ContractViewSql.ENRICHMENT_QUEUE_COUNT + ContractViewSql.ENRICHMENT_QUEUE_FILTER,
      nativeQuery = true)
  Page<EnrichmentQueueView> findCandidatePage(
      @Param("animeId") long animeId,
      @Param("episodeFrom") Integer episodeFrom,
      @Param("episodeTo") Integer episodeTo,
      @Param("blockType") String blockType,
      @Param("failedCondition") String failedCondition,
      Pageable pageable);

  /**
   * 후보 한 건 — 판정 적재의 실존·작품 일치 판정 재료다.
   *
   * <p>작품 축을 좁히기에 두는 것이 이 조회의 요점이다. 후보 식별자만으로 찾으면 <strong>남의 워크스페이스의 후보</strong>에 판정을 적재할 수 있고, 그
   * 어긋남은 어느 층에서도 예외를 내지 않는다.
   *
   * @return 그 작품의 대기 후보에 없으면 비어 있다. 소화돼 모수를 벗어난 후보도 같다
   */
  Optional<EnrichmentQueueView> findByAnimeIdAndCandidateId(long animeId, UUID candidateId);
}
