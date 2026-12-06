package com.yris.admin.review.service;

import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.RebuildPendingSummaryRow;
import com.yris.admin.review.dto.interdomain.result.RebuildPendingResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 다음 증분 잡에서 다시 만들어질 뷰 수 — 「사실만 반영」 뒤 개요 탭·사실 목록이 «반영 실행이 다시 만들 뷰»를 알리는 재료다.
 *
 * <p>세기만 하는 가벼운 표면에서 집계 한 문장으로 읽는다. 상태별 넷(승인·게시 중·숨김·그 밖)은 합이 전체이고 사람 수정본은 겹쳐 센다 — 화면은 «승인된 뷰 n개가
 * 다시 검수로 돌아온다»와 «사람이 고친 뷰 m개가 덮인다»를 따로 경고한다.
 */
@Service
@Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
public class RebuildPendingReader {

  private final DeltaFactViewRepository deltaFactViewRepository;

  public RebuildPendingReader(DeltaFactViewRepository deltaFactViewRepository) {
    this.deltaFactViewRepository = deltaFactViewRepository;
  }

  /** 집계. 기록이 없으면 전부 0이고 최근 시각은 비어 있다. */
  public RebuildPendingResult count(long animeId) {
    RebuildPendingSummaryRow row =
        deltaFactViewRepository.summarizeRebuildPending(FactQueryParams.animeId(animeId));
    long other = row.getTotal() - row.getApproved() - row.getPublished() - row.getHidden();
    return new RebuildPendingResult(
        row.getTotal(),
        row.getApproved(),
        row.getPublished(),
        row.getHidden(),
        other,
        row.getAdminEdited(),
        row.getTotal() == 0 ? null : row.getLatestRecordedAt());
  }
}
