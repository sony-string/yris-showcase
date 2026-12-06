package com.yris.admin.crossdb.guidegen.repository;

import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleView;
import com.yris.admin.crossdb.guidegen.entity.DeltaFieldRuleViewId;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * 원천 사실 목록의 조회 — 필드 규칙은 엔티티로, 나머지는 네이티브 조회 + 인터페이스 프로젝션으로 읽는다. 배선은 {@code GuideGenJpaConfig}가 준다.
 *
 * <p>사실·사용처·근거·다시 만들어질 뷰를 엔티티로 매핑하지 않는 이유는 둘이다. 출처를 알 수 없는 사용처 행은 사실 좌표가 비어 있어 엔티티 키로 읽을 수 없고, 사실
 * 표면은 쪽을 고르는 가벼운 모양과 쪽 상세의 무거운 모양을 따로 읽어야 한다 — 엔티티는 열 전부를 읽어 가벼운 모양이 성립하지 않는다.
 *
 * <p>목록 파라미터(저장 키·식별자·블록·회차)는 배열 리터럴 문자열 하나로 받는다. 원소 수와 무관하게 조회가 한 문장이라 쪽 크기가 문장 수를 바꾸지 않는다. 리터럴
 * 조립은 부르는 쪽이 한다.
 *
 * <p>{@code JpaRepository}가 아니라 {@code Repository} 마커를 상속한다 — 물려받으면 읽기 전용 뷰에 {@code save}·{@code
 * delete}가 열린다.
 */
public interface DeltaFactViewRepository
    extends Repository<DeltaFieldRuleView, DeltaFieldRuleViewId> {

  /** 필드 규칙 전량 — 정렬은 부르는 쪽이 블록 순서로 한다. */
  List<DeltaFieldRuleView> findAll();

  /** 한 블록의 필드 규칙 — 쓰기 검사의 재료. */
  List<DeltaFieldRuleView> findByBlockType(String blockType);

  /** 하한이 있는 항목 배열 규칙 — 지울 수 없는 항목 판정의 재료다. */
  List<DeltaFieldRuleView> findByValueKindAndMinItemsGreaterThanEqual(
      String valueKind, int minItems);

  /**
   * 대상 쪽 — 거른 사실을 대상으로 묶어 정렬하고 커서 다음부터 {@code limit}개.
   *
   * @param subjects 대상 고르기 배열 리터럴. 안 고르면 {@code null}
   * @param blockOrder 계약 블록 순서 배열 리터럴
   * @param afterRisk 커서 — 네 칸은 함께 비거나 함께 찬다
   */
  @Query(value = ContractViewSql.FACT_SUBJECT_PAGE_SELECT, nativeQuery = true)
  List<SubjectPageRow> findSubjectPage(
      @Param("animeId") long animeId,
      @Param("episode") Integer episode,
      @Param("block") String block,
      @Param("risk") String risk,
      @Param("subjects") String subjects,
      @Param("blockOrder") String blockOrder,
      @Param("afterRisk") Integer afterRisk,
      @Param("afterEpisode") Integer afterEpisode,
      @Param("afterBlock") String afterBlock,
      @Param("afterKey") String afterKey,
      @Param("limit") int limit);

  /** 거른 사실 중 읽기 전용 사실 수. */
  @Query(value = ContractViewSql.FACT_READ_ONLY_COUNT, nativeQuery = true)
  long countReadOnlyFacts(
      @Param("animeId") long animeId,
      @Param("episode") Integer episode,
      @Param("block") String block,
      @Param("risk") String risk);

  /**
   * 쪽 상세 — 쪽에 고른 대상 짝의 사실만.
   *
   * @param foldKeys 쪽 대상의 저장 키 배열 리터럴({@code {"k1","k2"}})
   * @param subjectBlocks 대상 짝의 블록 배열 리터럴 — {@code subjectKeys}와 같은 길이·같은 순서
   * @param subjectKeys 대상 짝의 대표 키 배열 리터럴
   */
  @Query(value = ContractViewSql.FACT_DETAIL_SELECT, nativeQuery = true)
  List<FactDetailRow> findFactDetails(
      @Param("animeId") long animeId,
      @Param("foldKeys") String foldKeys,
      @Param("subjectBlocks") String subjectBlocks,
      @Param("subjectKeys") String subjectKeys,
      @Param("episode") Integer episode,
      @Param("block") String block,
      @Param("risk") String risk);

  /** 사용처 요약 — 쪽 사실의 저장 키로. */
  @Query(value = ContractViewSql.FACT_USAGE_SUMMARY_SELECT, nativeQuery = true)
  List<UsageSummaryRow> summarizeUsage(
      @Param("animeId") long animeId, @Param("foldKeys") String foldKeys);

  /** 출처를 알 수 없는 뷰 전량. */
  @Query(value = ContractViewSql.FACT_UNKNOWN_USE_VIEW_SELECT, nativeQuery = true)
  List<UnknownUseViewRow> findUnknownUseViews(@Param("animeId") long animeId);

  /**
   * 그 블록들의 출처를 알 수 없는 뷰.
   *
   * @param blocks 블록 배열 리터럴
   */
  @Query(value = ContractViewSql.FACT_UNKNOWN_USE_VIEW_IN_BLOCKS_SELECT, nativeQuery = true)
  List<UnknownUseViewRow> findUnknownUseViewsInBlocks(
      @Param("animeId") long animeId, @Param("blocks") String blocks);

  /** 사실 하나의 사용처 전량. */
  @Query(value = ContractViewSql.FACT_USAGE_SELECT, nativeQuery = true)
  List<UsageRow> findUsage(
      @Param("animeId") long animeId,
      @Param("episode") int episode,
      @Param("block") String block,
      @Param("foldKey") String foldKey);

  /**
   * 대상 이름 — 등재 표면의 열 셋.
   *
   * @param entityIds 식별자 배열 리터럴
   */
  @Query(value = ContractViewSql.FACT_ENTITY_NAME_SELECT, nativeQuery = true)
  List<EntityNameRow> findEntityNames(
      @Param("animeId") long animeId, @Param("entityIds") String entityIds);

  /** 열린 원천 사실 명령 전량 — 적재 시각순. */
  @Query(value = ContractViewSql.OPEN_SOURCE_FACT_COMMAND_SELECT, nativeQuery = true)
  List<OpenSourceFactCommandRow> findOpenSourceFactCommands(@Param("animeId") long animeId);

  /** 열린 원천 사실 명령 전량과 그 접기 키의 대표 키 — 적재 시각순. */
  @Query(value = ContractViewSql.OPEN_SOURCE_FACT_COMMAND_LIST_SELECT, nativeQuery = true)
  List<ListedSourceFactCommandRow> findOpenSourceFactCommandsWithCanonical(
      @Param("animeId") long animeId);

  /**
   * 필수 블록의 쪽 회차별 활성 사실.
   *
   * @param blocks 블록 배열 리터럴
   * @param episodes 회차 배열 리터럴({@code {3,7}})
   */
  @Query(value = ContractViewSql.REQUIRED_BLOCK_FACT_COUNT_SELECT, nativeQuery = true)
  List<RequiredBlockFactRow> countRequiredBlockFacts(
      @Param("animeId") long animeId,
      @Param("blocks") String blocks,
      @Param("episodes") String episodes);

  /** 사실 하나의 근거. 행이 없으면 그 사실이 없다. */
  @Query(value = ContractViewSql.FACT_EVIDENCE_SELECT, nativeQuery = true)
  List<EvidenceRow> findEvidence(
      @Param("animeId") long animeId,
      @Param("episode") int episode,
      @Param("block") String block,
      @Param("foldKey") String foldKey,
      @Param("ordinal") int ordinal);

  /** 다시 만들어질 뷰 수 — 집계 한 행(기록이 없어도 값이 전부 0인 행이 온다). */
  @Query(value = ContractViewSql.REBUILD_PENDING_SUMMARY_SELECT, nativeQuery = true)
  RebuildPendingSummaryRow summarizeRebuildPending(@Param("animeId") long animeId);

  /** 회차·블록·저장 키의 활성 사실 — 순번순. 같은 키가 둘이면 두 행이다. */
  @Query(value = ContractViewSql.FACT_TARGET_SELECT, nativeQuery = true)
  List<FactTargetRow> findFactTargets(
      @Param("animeId") long animeId,
      @Param("episode") int episode,
      @Param("block") String block,
      @Param("foldKey") String foldKey);

  /** 같은 블록·대표 키의 활성 사실 전부. */
  @Query(value = ContractViewSql.SUBJECT_FACT_SELECT, nativeQuery = true)
  List<SubjectFactRow> findSubjectFacts(
      @Param("animeId") long animeId,
      @Param("block") String block,
      @Param("canonical") String canonical);

  /** 한 경계 뷰들의 다시 만들어질 뷰 표시 — 기록이 있는 뷰만 행이 있다. */
  @Query(value = ContractViewSql.REBUILD_PENDING_BY_BOUNDARY_SELECT, nativeQuery = true)
  List<RebuildPendingFlagRow> findRebuildPendingFlags(
      @Param("animeId") long animeId, @Param("boundaryN") int boundaryN);

  /** 뷰 하나의 다시 만들어질 뷰 표시. 기록이 없으면 비어 있다. */
  @Query(value = ContractViewSql.REBUILD_PENDING_BY_VIEW_SELECT, nativeQuery = true)
  Optional<RebuildPendingFlagRow> findRebuildPendingFlag(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("blockType") String blockType);

  /** 한 경계 뷰들의 사람 확인 대기로 붙든 공개 회차 기록 — 붙든 기록이 있는 뷰만 행이 있다. */
  @Query(value = ContractViewSql.NAME_REVEAL_HOLD_BY_BOUNDARY_SELECT, nativeQuery = true)
  List<NameRevealHoldRow> findNameRevealHolds(
      @Param("animeId") long animeId, @Param("boundaryN") int boundaryN);

  /** 뷰 하나의 사람 확인 대기로 붙든 공개 회차 기록. 붙든 기록이 없으면 비어 있다. */
  @Query(value = ContractViewSql.NAME_REVEAL_HOLD_BY_VIEW_SELECT, nativeQuery = true)
  List<NameRevealHoldRow> findNameRevealHoldsOfView(
      @Param("animeId") long animeId,
      @Param("boundaryN") int boundaryN,
      @Param("lang") String lang,
      @Param("blockType") String blockType);

  /** 대상 쪽 한 줄 — 대상 하나. 별칭 규칙은 {@link RegisteredAnimeViewRepository.RegisteredAnimeRow}와 같다. */
  interface SubjectPageRow {

    String getBlock();

    String getCanonicalFoldKey();

    /** 위험 있으면 0, 없으면 1. */
    int getRiskTier();

    int getFirstEpisode();

    String getSubjectLabel();

    /** 서로 다른 저장 키의 JSON 배열 원문 — 순서는 정하지 않는다. */
    String getFoldKeys();
  }

  /** 쪽 상세 한 줄 — 조립이 쓰는 열만, JSONB 자리는 문자열 원문이다. */
  interface FactDetailRow {

    int getEpisodeOrdinal();

    String getBlock();

    String getLane();

    String getFillerArcId();

    String getFoldKey();

    String getCanonicalFoldKey();

    int getFactOrdinal();

    int getSameKeyCount();

    String getKind();

    String getPayload();

    /** 항목 경로 → {@code {full, own}} 지문의 JSON 객체 원문. */
    String getItemDigests();

    /** 그 값이 처음 지금 모양이 된 판의 묶음 출처. */
    String getFactOrigin();

    Integer getOriginVersion();

    Instant getExtractedAt();

    String getRiskState();

    boolean getForwardBleed();

    boolean getHallucination();

    String getHallucinationClaims();
  }

  /** 사용처 요약 한 줄 — 쓰임 종류는 JSON 배열 원문이다. */
  interface UsageSummaryRow {

    String getBlock();

    String getFoldKey();

    int getEpisodeOrdinal();

    long getViewCount();

    int getFirstBoundary();

    String getUseKinds();
  }

  /** 출처를 알 수 없는 뷰 한 줄. */
  interface UnknownUseViewRow {

    String getViewBlockType();

    int getBoundaryN();

    String getLang();

    String getViewStatus();
  }

  /** 사용처 한 줄 — 뷰 하나의 쓰임 하나. */
  interface UsageRow {

    int getBoundaryN();

    String getLang();

    String getViewBlockType();

    String getViewStatus();

    boolean getAdminEdited();

    String getUseKind();

    String getFactPath();
  }

  /** 대상 이름 한 줄. */
  interface EntityNameRow {

    String getEntityId();

    String getSurfaceEn();

    /** 한국어 표기를 확보하지 못했으면 {@code null}이다. */
    String getDisplayKo();
  }

  /** 열린 원천 사실 명령 한 줄 — 대상 키·교정값은 원문이다. */
  interface OpenSourceFactCommandRow {

    UUID getCommandId();

    String getActorName();

    Instant getCreatedAt();

    String getTargetKey();

    String getCorrection();

    /** 마지막 소화 실패 종류. 실패한 적이 없거나 그 뒤 성공했으면 {@code null}이다. */
    String getLastDigestFailure();

    Instant getLastDigestFailedAt();
  }

  /** 사실 목록의 대기 명령 한 줄 — {@link OpenSourceFactCommandRow}에 그 명령 접기 키의 대표 키가 더 붙는다. */
  interface ListedSourceFactCommandRow {

    UUID getCommandId();

    String getActorName();

    Instant getCreatedAt();

    String getTargetKey();

    String getCorrection();

    /** 마지막 소화 실패 종류. 실패한 적이 없거나 그 뒤 성공했으면 {@code null}이다. */
    String getLastDigestFailure();

    Instant getLastDigestFailedAt();

    /** 같은 블록·저장 키의 활성 사실이 없으면 {@code null}이다 — 저장 키 자신이 대표 키다. */
    String getCanonicalFoldKey();
  }

  /** 필수 블록 사실 수 한 줄. */
  interface RequiredBlockFactRow {

    int getEpisodeOrdinal();

    String getBlock();

    String getFoldKey();

    String getCanonicalFoldKey();

    long getFactCount();
  }

  /** 근거 한 줄 — 인용 줄·참조 사실은 JSON 원문이다. */
  interface EvidenceRow {

    String getEvidenceKind();

    String getPlotBasis();

    String getLines();

    String getEvidenceState();

    boolean getPreCorrection();

    String getWikiPageTitle();

    String getWikiRevisionRecorded();

    String getWikiRevisionCurrent();

    String getCandidateContent();

    String getRefFacts();
  }

  /** 다시 만들어질 뷰 집계 한 행. */
  interface RebuildPendingSummaryRow {

    long getTotal();

    long getApproved();

    long getPublished();

    long getHidden();

    long getAdminEdited();

    /** 기록이 하나도 없으면 {@code null}이다. */
    Instant getLatestRecordedAt();
  }

  /** 쓰기가 다시 읽는 사실 한 줄. */
  interface FactTargetRow {

    int getEpisodeOrdinal();

    String getBlock();

    String getFoldKey();

    String getCanonicalFoldKey();

    String getSubjectLabel();

    int getFactOrdinal();

    int getSameKeyCount();

    String getPayload();

    String getItemDigests();

    boolean getReadOnly();
  }

  /** 대상 전체의 사실 한 줄. */
  interface SubjectFactRow {

    int getEpisodeOrdinal();

    String getFoldKey();

    boolean getReadOnly();
  }

  /** 뷰 하나의 다시 만들어질 뷰 기록 — 두 기록 중 이른 시각과 까닭, 대표 판이 사람 수정본인가. */
  interface RebuildPendingFlagRow {

    String getLang();

    String getBlockType();

    Instant getRecordedAt();

    /** {@code fact}(사실 교정) · {@code reveal}(공개 회차) · {@code both}. */
    String getOrigin();

    /** 대표 판이 사람 수정본인가. 기록 뷰가 축 정리로 사라졌으면 {@code null}이다. */
    Boolean getAdminEdited();
  }

  /** 뷰 하나의 붙든 공개 회차 기록 — 붙든 대표 판 번호와 지금 대표 판 번호, 지금 대표 판이 사람 수정본인가. */
  interface NameRevealHoldRow {

    String getLang();

    String getBlockType();

    /** 잡이 붙들 때의 대표 판 번호(사람 수정본). */
    Integer getHeldVersion();

    /** 지금 대표 판 번호. 뷰가 축 정리로 사라졌으면 {@code null}이다. */
    Integer getActiveVersion();

    /** 지금 대표 판이 사람 수정본인가. 뷰가 사라졌으면 거짓이다. */
    Boolean getAdminEdited();
  }
}
