package com.yris.admin.review.service;

import com.yris.admin.common.contract.ViewKey;
import com.yris.admin.common.observability.TraceUrlAssembler;
import com.yris.admin.crossdb.guidegen.entity.ReviewCardTargetView;
import com.yris.admin.crossdb.guidegen.entity.ViewVersionsView;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository;
import com.yris.admin.crossdb.guidegen.repository.AdminActivityViewRepository.OpenCommandCountRow;
import com.yris.admin.crossdb.guidegen.repository.ContractViewSql;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.NameRevealHoldRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.RebuildPendingFlagRow;
import com.yris.admin.crossdb.guidegen.repository.ReviewCardTargetViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewDetailRow;
import com.yris.admin.crossdb.guidegen.repository.ReviewQueueViewRepository.ReviewStateRow;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository;
import com.yris.admin.crossdb.guidegen.repository.ViewVersionsViewRepository.VersionRow;
import com.yris.admin.review.dto.interdomain.result.ReviewQueueResult;
import com.yris.admin.review.dto.interdomain.result.ReviewViewDetailResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionPayloadResult;
import com.yris.admin.review.dto.interdomain.result.ViewVersionsResult;
import com.yris.admin.review.exception.ReviewException;
import com.yris.admin.review.service.ApprovalPolicy.ViewState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 검수 작업대의 조회 4종이 계약 뷰를 읽는 자리 — 목록·상세·판 이력·판 본문.
 *
 * <p>목록은 네 조회(행·미소화 명령 집계·다시 만들어질 예정 표시·최대 경계)를 <strong>한 트랜잭션</strong>에서 낸다. 행별 자격 판정이 명령 집계를 재료로
 * 쓰므로 두 조회의 시점이 갈리면 «묶어 올릴 수 있다»가 방금 적재된 명령을 모른 채 나간다.
 *
 * <p>상세의 본문·사유는 네이티브 프로젝션으로 읽고 공용 엔티티에 얹지 않는다 — 작품 게시 탭이 같은 표면을 경계 단위 전량으로 끌어 쓴다.
 *
 * <p>트랜잭션 매니저 이름을 매번 적는다 — 근거는 {@code yris-docs/context/backend/cross-database.md}의 매니저 명시 규칙 참조.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class ReviewQueueReader {

  /** 검수 대상 — 사람 승인 판정을 아직 거치지 않은 두 상태. 대시보드의 검수 대기 셈과 같은 조건이다. */
  private static final Set<String> UNREVIEWED_STATUSES =
      Set.of(PendingStatuses.DRAFT, PendingStatuses.VALIDATED);

  private final ReviewQueueViewRepository reviewQueueViewRepository;
  private final ReviewCardTargetViewRepository reviewCardTargetViewRepository;
  private final ViewVersionsViewRepository viewVersionsViewRepository;
  private final AdminActivityViewRepository adminActivityViewRepository;
  private final DeltaFactViewRepository deltaFactViewRepository;
  private final ReviewDetailTranslator reviewDetailTranslator;
  private final TraceUrlAssembler traceUrlAssembler;
  private final ObjectMapper objectMapper;

  public ReviewQueueReader(
      ReviewQueueViewRepository reviewQueueViewRepository,
      ReviewCardTargetViewRepository reviewCardTargetViewRepository,
      ViewVersionsViewRepository viewVersionsViewRepository,
      AdminActivityViewRepository adminActivityViewRepository,
      DeltaFactViewRepository deltaFactViewRepository,
      ReviewDetailTranslator reviewDetailTranslator,
      TraceUrlAssembler traceUrlAssembler,
      ObjectMapper objectMapper) {
    this.reviewQueueViewRepository = reviewQueueViewRepository;
    this.reviewCardTargetViewRepository = reviewCardTargetViewRepository;
    this.viewVersionsViewRepository = viewVersionsViewRepository;
    this.adminActivityViewRepository = adminActivityViewRepository;
    this.deltaFactViewRepository = deltaFactViewRepository;
    this.reviewDetailTranslator = reviewDetailTranslator;
    this.traceUrlAssembler = traceUrlAssembler;
    this.objectMapper = objectMapper;
  }

  /**
   * 목록 — 지정 경계·언어의 행과 그 언어의 최대 경계.
   *
   * <p>최대 경계는 두 필터와 무관하다. 언어를 바꾸면 그 언어 기준으로 다시 온다. 뷰가 하나도 없으면 최대 경계도 행도 비고, 그것이 오류가 아니라 «아직 만들어진 것이
   * 없다»는 답이다.
   *
   * @param animeId 대상 작품
   * @param boundary 경계 회차. {@code null}이면 최대 경계에 착지한다
   * @param lang 뷰 언어
   * @param unreviewedOnly 참이면 검수 대상(초안·검증) 행만 남긴다
   */
  public ReviewQueueResult queue(
      long animeId, Integer boundary, String lang, boolean unreviewedOnly) {
    Integer maxBoundary = viewVersionsViewRepository.findMaxActiveBoundary(animeId, lang);
    if (maxBoundary == null) {
      return new ReviewQueueResult(null, List.of());
    }
    int boundaryN = boundary == null ? maxBoundary : boundary;
    List<ReviewStateRow> rows = reviewQueueViewRepository.findStates(animeId, boundaryN);
    Map<String, ViewState> sources = new HashMap<>();
    for (ReviewStateRow row : rows) {
      if (ApprovalPolicy.SOURCE_LANG.equals(row.getLang())) {
        sources.put(row.getBlockType(), ViewState.of(row));
      }
    }
    Map<String, Long> pendingCounts = pendingCounts(animeId, boundaryN, lang);
    Map<String, RebuildPendingFlagRow> rebuildFlags = new HashMap<>();
    for (RebuildPendingFlagRow flag :
        deltaFactViewRepository.findRebuildPendingFlags(animeId, boundaryN)) {
      if (lang.equals(flag.getLang())) {
        rebuildFlags.put(flag.getBlockType(), flag);
      }
    }
    Map<String, List<NameRevealHoldRow>> holds = new HashMap<>();
    for (NameRevealHoldRow hold : deltaFactViewRepository.findNameRevealHolds(animeId, boundaryN)) {
      if (lang.equals(hold.getLang())) {
        holds.computeIfAbsent(hold.getBlockType(), blockType -> new ArrayList<>()).add(hold);
      }
    }

    List<ReviewQueueResult.Item> items = new ArrayList<>();
    for (ReviewStateRow row :
        rows.stream()
            .filter(row -> lang.equals(row.getLang()))
            .filter(row -> !unreviewedOnly || UNREVIEWED_STATUSES.contains(row.getStatus()))
            .sorted(Comparator.comparing(ReviewStateRow::getBlockType, BlockTypeOrder.COMPARATOR))
            .toList()) {
      ViewState state = ViewState.of(row);
      long pending = pendingCounts.getOrDefault(row.getBlockType(), 0L);
      RebuildPendingFlagRow flag = rebuildFlags.get(row.getBlockType());
      boolean rebuildPending = flag != null;
      RebuildMarks marks = RebuildMarks.of(flag, holds.getOrDefault(row.getBlockType(), List.of()));
      items.add(
          new ReviewQueueResult.Item(
              new ViewKey(animeId, boundaryN, row.getLang(), row.getBlockType()).serialize(),
              row.getBlockType(),
              row.getStatus(),
              state.signalCount(),
              ApprovalPolicy.isBatchApprovable(state, pending, sources.get(row.getBlockType())),
              rebuildPending,
              rebuildPending ? flag.getRecordedAt() : null,
              marks.origin(),
              marks.revisitView()));
    }
    return new ReviewQueueResult(maxBoundary, items);
  }

  /**
   * 상세 — 판정 재료 전부와 카드 지목 동봉.
   *
   * @throws ReviewException 활성 판이 없을 때 — 어휘 밖 블록 종류도 같은 답이다(그런 행은 원천 표의 제약으로 존재하지 않는다)
   */
  public ReviewViewDetailResult detail(ViewKey viewKey) {
    ReviewDetailRow row =
        reviewQueueViewRepository
            .findDetail(
                viewKey.animeId(),
                viewKey.boundaryN(),
                viewKey.lang(),
                viewKey.blockType(),
                viewKey.animeIdText(),
                viewKey.boundaryText(),
                viewKey.lang(),
                viewKey.blockType())
            .orElseThrow(() -> viewMissing(viewKey));
    List<ReviewCardTargetView> cards =
        reviewCardTargetViewRepository
            .findByAnimeIdAndBoundaryNAndLangAndBlockTypeOrderByViewPathAsc(
                viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType());
    RebuildMarks marks =
        RebuildMarks.of(
            deltaFactViewRepository
                .findRebuildPendingFlag(
                    viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType())
                .orElse(null),
            deltaFactViewRepository.findNameRevealHoldsOfView(
                viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType()));
    return reviewDetailTranslator.translate(
        row, cards, traceUrlAssembler.assemble(row.getGeneratedTraceId()), marks);
  }

  /** 판 이력 — 본문 없이 최신 판부터. 판이 하나도 없다는 것은 그 뷰가 산출된 적 없다는 뜻이다. */
  public ViewVersionsResult versions(ViewKey viewKey) {
    List<VersionRow> rows =
        viewVersionsViewRepository.findVersionRows(
            viewKey.animeId(), viewKey.boundaryN(), viewKey.lang(), viewKey.blockType());
    if (rows.isEmpty()) {
      throw viewMissing(viewKey);
    }
    return new ViewVersionsResult(
        rows.stream()
            .map(
                row ->
                    new ViewVersionsResult.Item(
                        row.getVersion(),
                        row.getActive(),
                        row.getStatus(),
                        row.getCreatedAt(),
                        row.getVersionPublishedAt(),
                        row.getAdminEdited()))
            .toList());
  }

  /** 고른 판의 본문 하나. */
  public ViewVersionPayloadResult version(ViewKey viewKey, int version) {
    ViewVersionsView row =
        viewVersionsViewRepository
            .findByAnimeIdAndBoundaryNAndLangAndBlockTypeAndVersion(
                viewKey.animeId(),
                viewKey.boundaryN(),
                viewKey.lang(),
                viewKey.blockType(),
                version)
            .orElseThrow(
                () ->
                    ReviewException.notFound(
                        "version %d of view %s does not exist"
                            .formatted(version, viewKey.serialize())));
    return new ViewVersionPayloadResult(objectMapper.readTree(row.getPayload()));
  }

  /** 요청 언어 행의 미소화 명령 수 — 블록 종류별. 명령이 없는 뷰는 항목이 없고 부르는 쪽이 0으로 읽는다. */
  private Map<String, Long> pendingCounts(long animeId, int boundaryN, String lang) {
    Map<String, Long> counts = new HashMap<>();
    for (OpenCommandCountRow row :
        adminActivityViewRepository.countOpenCommandsByView(
            animeId, Long.toString(animeId), Integer.toString(boundaryN))) {
      if (lang.equals(row.getLang())) {
        counts.put(row.getBlockType(), row.getOpenCount());
      }
    }
    return counts;
  }

  private static ReviewException viewMissing(ViewKey viewKey) {
    return ReviewException.notFound("view %s does not exist".formatted(viewKey.serialize()));
  }

  /** 검수 대기 상태 어휘 — 대시보드가 세는 조건({@link ContractViewSql#PENDING_REVIEW_STATUSES})과 같은 두 값이다. */
  private static final class PendingStatuses {
    static final String DRAFT = "draft";
    static final String VALIDATED = "validated";

    private PendingStatuses() {}
  }
}
