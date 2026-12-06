package com.yris.admin.member.service;

import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository;
import com.yris.admin.crossdb.core.repository.NicknameAiReviewRepository.NicknameReviewRow;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewPageResult;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult;
import com.yris.admin.member.dto.interdomain.result.NicknameReviewRowResult.Thresholds;
import com.yris.admin.member.service.NicknameReviewRequestValidator.ListCriteria;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 닉네임 검토 목록의 {@code yris_core} 읽기 — 읽기 전용 core 트랜잭션 하나다. 목록은 기록을 남기지 않는다(회원 목록과 같다).
 *
 * <p>한 줄을 결과로 바꾸는 식({@link #toResult})을 확인 경로({@link NicknameReviewWriter})도 쓴다. 두 경로가 따로 만들면 «목록에서
 * 본 행»과 «확인 뒤 받은 행»이 다른 모양이 된다.
 */
@Service
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class NicknameReviewReader {

  private final NicknameAiReviewRepository nicknameAiReviewRepository;

  public NicknameReviewReader(NicknameAiReviewRepository nicknameAiReviewRepository) {
    this.nicknameAiReviewRepository = nicknameAiReviewRepository;
  }

  /**
   * 목록 한 페이지 — 범위 밖 페이지는 빈 목록과 실제 전체 건수다.
   *
   * <p>오프셋이 JDBC 가 받는 범위({@code int})를 넘는 페이지는 행을 읽지 않고 건수만 센다({@code MemberReader#page} 선례). 그대로
   * 넘기면 데이터 접근 층이 범위 초과로 실패해 «DB 가 지금 없다»(503)로 잘못 보인다.
   */
  public NicknameReviewPageResult page(ListCriteria criteria) {
    long offset = (long) (criteria.page() - 1) * criteria.size();
    if (offset > Integer.MAX_VALUE) {
      long total = nicknameAiReviewRepository.countRows(criteria.statuses());
      return new NicknameReviewPageResult(List.of(), criteria.page(), criteria.size(), total);
    }
    Page<NicknameReviewRow> found =
        nicknameAiReviewRepository.findRows(
            criteria.statuses(), PageRequest.of(criteria.page() - 1, criteria.size()));
    return new NicknameReviewPageResult(
        found.getContent().stream().map(NicknameReviewReader::toResult).toList(),
        criteria.page(),
        criteria.size(),
        found.getTotalElements());
  }

  /** 프로젝션 한 줄 → 결과. 코드는 0 채움 6자리, 상태·경로는 이름 문자열이다. 점수·기준값은 손대지 않는다. */
  static NicknameReviewRowResult toResult(NicknameReviewRow row) {
    return new NicknameReviewRowResult(
        row.getUid().toString(),
        row.getNickname(),
        NicknameRules.format(row.getNicknameCode()),
        row.getJudgedNickname(),
        row.getInappropriate(),
        row.getPolitical(),
        row.getImpersonation(),
        row.getMaxScore(),
        new Thresholds(
            row.getInappropriateThreshold(),
            row.getPoliticalThreshold(),
            row.getImpersonationThreshold()),
        row.getJudgedAt(),
        row.getStatus().name(),
        row.getReviewedAt(),
        row.getReviewedBy(),
        row.getReviewedVia() == null ? null : row.getReviewedVia().name());
  }
}
