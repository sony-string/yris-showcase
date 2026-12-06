package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.ReviewQueueView;
import com.yris.admin.crossdb.guidegen.entity.ReviewQueueViewId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 검수 작업대 뷰 조회.
 *
 * <p>대시보드가 쓰는 값은 <strong>작품별 개수</strong>라 이 리포지토리가 아니라 집계 쿼리를 탄다({@link ContractViewSql}) — 행을 전부
 * 들어 자바에서 세면 뷰 수백 건이 그대로 힙에 올라오고, 그 합을 목록 행과 요약 타일이 각각 다시 구한다.
 *
 * <p>그래서 여기 남는 것은 <strong>매핑이 실제로 서는지 확인하는 진입점</strong> 하나다. 계약 뷰의 컬럼·타입이 바뀌면 집계 쿼리는 별칭만 보므로 조용히 다른
 * 값을 낼 수 있지만, 엔티티 매핑은 첫 조회에서 시끄럽게 터진다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 물려받으면 읽기 전용 뷰에 {@code save}·{@code
 * delete}가 열린다.
 */
public interface ReviewQueueViewRepository extends Repository<ReviewQueueView, ReviewQueueViewId> {

  /** 한 작품의 활성 판 뷰 전량. 상태로 좁히지 않는다 — 좁힘은 세는 쪽의 조건이다. */
  List<ReviewQueueView> findByAnimeId(long animeId);

  /**
   * 한 <strong>경계</strong>의 활성 판 뷰 전량 — 게시 표·지표·격리 안내가 한 목록에서 나온다.
   *
   * <p>언어로 좁히지 않는다. 게시 축 응답이 세 축을 서로 다르게 쓰기 때문이다(FR-4 · FR-5): 표와 업로드 목록은 <strong>선택 언어</strong>지만
   * 지표 3종과 격리 안내는 <strong>양 언어 합산</strong>이다 — 실행이 ko·en을 함께 올리므로, 선택 언어로 좁히면 반대 언어만 격리된 뷰의 제외 사실이
   * 화면에서 사라진다. 한 번 읽어 자바에서 가르는 쪽이 두 번 읽어 두 모수를 만드는 쪽보다 어긋날 자리가 적다.
   *
   * <p>한 경계의 행은 최대 20건이다(블록 10종 × 언어 2). 쪽을 나눌 규모가 아니다.
   */
  List<ReviewQueueView> findByAnimeIdAndBoundaryN(long animeId, int boundaryN);

  /**
   * 그 작품 <strong>전체</strong>의 게시 중 뷰 수 — 「작품을 숨기면 사라질 게시본」의 건수다(FR-13 · US-4.1).
   *
   * <p>경계가 아니라 작품이 모수인 것이 계약이다(ARCH-FDH-146 §4.1). 어드민이 확인 대화에서 읽는 값은 «지금 보고 있는 회차에서 몇 건»이 아니라 «이
   * 작품에서 몇 건»이고, 경계로 좁히면 그 수치가 실제 영향 범위보다 작아 보인다.
   */
  long countByAnimeIdAndStatus(long animeId, String status);

  /**
   * 그 작품에서 게시 중인 뷰의 <strong>최대 경계</strong> — 게시 상한이다(FR-11 · SD-2).
   *
   * <p>저장하지 않고 실행이 끝날 때마다 다시 센다. 방금 올린 경계를 그대로 상한으로 쓰지 않는 이유는 부분 실패다 — 여섯 중 둘이 실패한 실행에서 «12화까지
   * 나갔다»고 적으면 실제와 갈린다. 다시 세면 어떤 실패가 끼어들었든 저장소가 말하는 사실이 나온다.
   *
   * <p>언어를 가르지 않는다. 두 언어가 같은 값이어야 하기 때문이고(SC-4), 실행이 경계 단위라 그 성질이 저절로 성립한다.
   *
   * @return 게시 중인 뷰가 하나도 없으면 {@code null} — 그 작품은 아직 아무것도 안 나갔다
   */
  @Query(
      """
      select max(view.boundaryN)
        from ReviewQueueView view
       where view.animeId = :animeId
         and view.status = :status
      """)
  Integer findMaxPublishedBoundary(@Param("animeId") long animeId, @Param("status") String status);

  /**
   * 한 경계의 활성 판 뷰 전량의 <strong>상태 축</strong> — 목록 행과 승인 사전 판정의 재료다. 언어를 가르지 않는다.
   *
   * <p>엔티티가 아니라 프로젝션인 것은 <strong>신선도</strong> 때문이다. 상태 전이 함수를 부르는 쓰기 트랜잭션 안에서 판정 재료를 읽고 호출 뒤 다시
   * 읽는데, 엔티티 조회는 영속성 컨텍스트에 이미 든 인스턴스를 그대로 돌려줘 두 번째 읽기가 낡는다. 프로젝션은 매번 저장소가 말하는 값이다.
   *
   * <p>번역 행의 승인 자격은 같은 경계의 원어 행을 함께 봐야 정해지므로 언어로 좁히지 않는다 — 한 번 읽어 자바에서 짝짓는 쪽이 두 번 읽어 시점이 갈리는 쪽보다
   * 어긋날 자리가 적다.
   */
  @Query(
      """
      select view.animeId as animeId,
             view.boundaryN as boundaryN,
             view.lang as lang,
             view.blockType as blockType,
             view.status as status,
             view.signalForwardBleed as signalForwardBleed,
             view.signalHarness as signalHarness,
             view.signalEnrichedAuto as signalEnrichedAuto,
             view.signalNameAuto as signalNameAuto,
             view.signalMaskingFallback as signalMaskingFallback,
             view.signalIsolation as signalIsolation,
             view.version as version
        from ReviewQueueView view
       where view.animeId = :animeId
         and view.boundaryN = :boundaryN
      """)
  List<ReviewStateRow> findStates(
      @Param("animeId") long animeId, @Param("boundaryN") int boundaryN);

  /**
   * 뷰 하나의 상태 축 — 검역 유지 확인·대표 판 선택의 사전 판정 재료다.
   *
   * <p>프로젝션인 이유는 {@link #findStates(long, int)}와 같다.
   *
   * @return 활성 판이 없으면 비어 있다 — 그 «비어 있음»이 곧 부재 판정이다
   */
  @Query(
      """
      select view.animeId as animeId,
             view.boundaryN as boundaryN,
             view.lang as lang,
             view.blockType as blockType,
             view.status as status,
             view.signalForwardBleed as signalForwardBleed,
             view.signalHarness as signalHarness,
             view.signalEnrichedAuto as signalEnrichedAuto,
             view.signalNameAuto as signalNameAuto,
             view.signalMaskingFallback as signalMaskingFallback,
             view.signalIsolation as signalIsolation,
             view.version as version
        from ReviewQueueView view
       where view.animeId = :animeId
         and view.boundaryN = :boundaryN
         and view.lang = :lang
         and view.blockType = :blockType
      """)
  Optional<ReviewStateRow> findState(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("blockType") String blockType);

  /**
   * 검수 상세 한 줄 — 판정 재료 전부.
   *
   * <p>네이티브 조회인 이유는 본문·사유 JSONB를 공용 엔티티에 얹지 않기 위해서다({@link ContractViewSql#REVIEW_DETAIL_SELECT}).
   *
   * @param viewAnimeId 대상 키 대조용 작품 문자열 — 개요 탭의 좁히기와 같은 조각을 심어 같은 값을 문자열로 한 번 더 받는다
   * @param viewBoundary 대상 키 대조용 경계 회차 문자열
   * @return 활성 판이 없으면 비어 있다
   */
  @Query(value = ContractViewSql.REVIEW_DETAIL_SELECT, nativeQuery = true)
  Optional<ReviewDetailRow> findDetail(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("blockType") String blockType,
      @Param("viewAnimeId") String viewAnimeId,
      @Param("viewBoundary") String viewBoundary,
      @Param("viewLang") String viewLang,
      @Param("viewBlockType") String viewBlockType);

  /** 뷰 하나의 상태 축 — 4튜플·상태·위험 신호 6종·활성 판 번호. 값의 뜻은 계약 뷰의 컬럼 설명이 정본이다. */
  interface ReviewStateRow {

    Long getAnimeId();

    Integer getBoundaryN();

    String getLang();

    String getBlockType();

    /** 뷰 상태. 닫힌 열거로 받지 않는다 — 계약이 값을 늘려도 목록이 서야 한다. */
    String getStatus();

    boolean getSignalForwardBleed();

    boolean getSignalHarness();

    boolean getSignalEnrichedAuto();

    boolean getSignalNameAuto();

    boolean getSignalMaskingFallback();

    boolean getSignalIsolation();

    /** 지금 유효한 판 번호 — 대표 판 선택이 «이미 그 판»을 가리는 재료다. */
    Integer getVersion();
  }

  /**
   * 검수 상세 한 줄 — 별칭이 곧 계약이다.
   *
   * <p>JSONB·배열 자리는 <strong>문자열 원문</strong>이다. 형태를 자바 타입으로 굳히지 않은 이유는 {@link
   * ContractViewSql#REVIEW_DETAIL_SELECT} 참조. {@code snake_case} 별칭 규칙은 {@link
   * RegisteredAnimeViewRepository.RegisteredAnimeRow} 참조.
   */
  interface ReviewDetailRow {

    String getStatus();

    /** 게시본 봉투 원문. */
    String getPayload();

    /** 본문 문자 수 — 계약이 {@code NOT NULL}이라 원시형으로 받는다. 비면 조용히 0이 되는 대신 시끄럽게 터진다. */
    int getPayloadLen();

    /** 남은 마스킹 토큰 수 — 같은 이유로 원시형이다. */
    int getMaskTokenCount();

    /** 마스킹을 일으킨 표면 목록의 JSON 배열 원문 — 빈 배열이 «마스킹 없음»이다. */
    String getMaskedSurfaces();

    boolean getAdminEdited();

    boolean getSignalForwardBleed();

    boolean getSignalHarness();

    boolean getSignalEnrichedAuto();

    boolean getSignalNameAuto();

    boolean getSignalMaskingFallback();

    boolean getSignalIsolation();

    String getReleasedBy();

    Instant getReleasedAt();

    String getQuarantineConfirmedBy();

    Instant getQuarantineConfirmedAt();

    String getQualityDecision();

    String getQualityStopReason();

    /** 지적 목록 원문. {@code null}은 채점 기록 자체가 없다는 뜻이라 빈 배열과 다르다. */
    String getQualityFindings();

    String getHarnessReasonCode();

    String getHarnessReasonDetail();

    String getForwardBleedReasonCode();

    String getForwardBleedReasonDetail();

    /** 누출 근거의 사실 번역 목록 원문. {@code null}이면 이 판에 누출 근거가 없다. */
    String getForwardBleedEvidenceFacts();

    String getIsolationReasonCode();

    String getIsolationReasonDetail();

    String getSourceQualityDecision();

    String getSourceQualityStopReason();

    String getSourceQualityFindings();

    String getAdvisoryScoreReasonCode();

    String getAdvisoryScoreReasonDetail();

    String getGeneratedTraceId();

    /** 같은 4튜플 원어(EN) 활성 판의 상태 — 번역 행 전용이고 원어 행·형제 부재는 {@code null}이다. */
    String getSourceStatus();

    /** 이 뷰를 대상으로 아직 소화되지 않은 명령 수 — 유형 불문. */
    long getPendingCommandCount();

    /** 사실만 반영으로 사실이 바뀌어 다음 잡에서 다시 만들어질 뷰인가 — 표시용이고 승인 재료가 아니다. */
    boolean getRebuildPending();

    /** 그 기록 시각 — 다시 만들어질 예정이 아니면 {@code null}. */
    Instant getRebuildPendingAt();
  }
}
