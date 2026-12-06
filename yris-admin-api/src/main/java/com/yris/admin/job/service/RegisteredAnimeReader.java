package com.yris.admin.job.service;

import com.yris.admin.crossdb.guidegen.repository.RegisteredAnimeViewRepository;
import com.yris.admin.crossdb.guidegen.repository.RegisteredAnimeViewRepository.RegisteredAnimeRow;
import com.yris.admin.job.dto.interdomain.result.RegisteredAnimeResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 등록 작품 목록을 읽는 자리 — <strong>목록 응답과 발주 검증이 여기 하나를 거친다</strong>.
 *
 * <p>결손 사유 배열을 서버가 조립한다. 뷰가 주는 것은 «위키 진입점이 비었나»·«블록 선택이 비었나»라는 두 판정 재료이고, 화면이 그것을 사유 문구로 옮기려면 어휘가
 * 필요하다 — 그 어휘를 클라이언트마다 만들면 화면끼리 다른 사유를 말한다.
 *
 * <p>트랜잭션 매니저 이름을 매번 적는다. 생략하면 어드민 자기 DB 경계에 붙어 파이프라인 저장소 조회가 엉뚱한 트랜잭션에 묶인 채 <strong>예외 없이</strong>
 * 성공한다.
 */
@Service
public class RegisteredAnimeReader {

  /** 위키 진입점이 비었다 — 계약이 정한 사유 어휘 그대로다. */
  private static final String WIKI_ENTRYPOINT_MISSING = "wiki_entrypoint_missing";

  /** 만들 블록을 하나도 고르지 않았다. */
  private static final String BLOCK_SELECTION_EMPTY = "block_selection_empty";

  private final RegisteredAnimeViewRepository registeredAnimeViewRepository;

  public RegisteredAnimeReader(RegisteredAnimeViewRepository registeredAnimeViewRepository) {
    this.registeredAnimeViewRepository = registeredAnimeViewRepository;
  }

  /** 등록 작품 전량. 정렬은 조회가 확정하므로 여기서 다시 손대지 않는다. */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public List<RegisteredAnimeResult> findAll() {
    return registeredAnimeViewRepository.findAllRegistered().stream()
        .map(RegisteredAnimeReader::toResult)
        .toList();
  }

  /**
   * 작품 하나 — 발주 검증이 쓰는 재료다.
   *
   * @return 등록 이력이 없으면 비어 있다. 그 «비어 있음»이 곧 부재 판정이다
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public Optional<RegisteredAnimeResult> find(long animeId) {
    return registeredAnimeViewRepository
        .findRegistered(animeId)
        .map(RegisteredAnimeReader::toResult);
  }

  /**
   * 열린 원천 사실 명령 수 — 「사실만 반영」 발주 검사가 쓴다.
   *
   * <p>작품 한 줄과 다른 읽기 트랜잭션이어도 된다. 둘 사이에 명령이 소화·취소돼도 파이프라인이 실행 때 다시 보고 소화 0건으로 끝날 뿐이다.
   */
  @Transactional(transactionManager = "guideGenTransactionManager", readOnly = true)
  public long openSourceFactCommandCount(long animeId) {
    return registeredAnimeViewRepository.countOpenSourceFactCommands(animeId);
  }

  private static RegisteredAnimeResult toResult(RegisteredAnimeRow row) {
    return new RegisteredAnimeResult(
        row.getAnimeId(),
        row.getDisplayTitle(),
        row.getWithdrawn(),
        incompleteReasons(row),
        row.getHasActiveJob(),
        row.getProgressedThrough(),
        requestedRange(row));
  }

  /** 사유 순서를 고정한다 — 화면이 두 사유를 늘 같은 순서로 그린다. */
  private static List<String> incompleteReasons(RegisteredAnimeRow row) {
    List<String> reasons = new ArrayList<>(2);
    if (row.getWikiEntrypointMissing()) {
      reasons.add(WIKI_ENTRYPOINT_MISSING);
    }
    if (row.getBlockSelectionEmpty()) {
      reasons.add(BLOCK_SELECTION_EMPTY);
    }
    return List.copyOf(reasons);
  }

  /**
   * 누적 요청 구간 — 한쪽만 있는 상태를 만들지 않는다.
   *
   * <p>뷰가 두 값을 같은 조건으로 합성하므로 함께 서거나 함께 빈다. 그럼에도 둘 다 있는지 보는 것은, 한쪽만 실린 행이 오면 «시작 없는 구간»이 화면에 그려지기
   * 때문이다.
   */
  private static RegisteredAnimeResult.EpisodeRange requestedRange(RegisteredAnimeRow row) {
    if (row.getRequestedStart() == null || row.getRequestedEnd() == null) {
      return null;
    }
    return new RegisteredAnimeResult.EpisodeRange(row.getRequestedStart(), row.getRequestedEnd());
  }
}
