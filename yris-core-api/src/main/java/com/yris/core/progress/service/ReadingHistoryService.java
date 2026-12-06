package com.yris.core.progress.service;

import com.yris.core.progress.dto.interdomain.command.SyncReadingHistoryCommand;
import com.yris.core.progress.dto.interdomain.query.ReadingHistoryQuery;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult;
import com.yris.core.progress.dto.interdomain.result.ReadingHistorySyncResult;
import com.yris.core.progress.repository.AnimeCatalogRepository;
import com.yris.core.progress.repository.GuideProgressRepository;
import com.yris.core.progress.repository.GuideRecentViewRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 두 축 통합 조회와 동기화의 공개 진입점 (FR-11 · FR-15).
 *
 * <p>조회는 여기서 바로 트랜잭션을 열지만 동기화는 열지 않는다 — 병합 트랜잭션은 {@link ReadingHistoryWriter}가 소유하고, 여기서는 경합 재시도만
 * 감싼다({@link DuplicateEvents}). 같은 클래스에서 자기 메서드를 부르면 프록시를 타지 않아 트랜잭션이 걸리지 않으므로 경계를 클래스로 갈랐다.
 */
@Service
@RequiredArgsConstructor
public class ReadingHistoryService {

  private final ReadingHistoryWriter readingHistoryWriter;
  private final GuideProgressRepository guideProgressRepository;
  private final GuideRecentViewRepository guideRecentViewRepository;
  private final AnimeCatalogRepository animeCatalogRepository;

  /**
   * 이어보기 입력 겸 동기화 전 서버 상태 — 전량 반환·서버 조립·2그룹 정렬 (§6 D-8).
   *
   * <p>값은 축별 <b>최신 이벤트에서 파생</b>한다(§4) — 저장된 "현재 값" 행이 따로 없다.
   *
   * <p>두 축이 모두 없으면 빈 목록이다 — 404가 아니다. "아직 아무것도 안 본 사용자"는 오류 상황이 아니다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public ReadingHistoryResult find(ReadingHistoryQuery query) {
    return ReadingHistoryAssembler.load(
        query.userId(), guideProgressRepository, guideRecentViewRepository, animeCatalogRepository);
  }

  /**
   * 로컬 스냅샷 병합 (FR-11 · §6 D-4).
   *
   * <p>같은 스냅샷을 다시 보내도 결과가 같다 — 이미 저장된 이벤트는 다시 넣지 않으므로 두 번째 요청은 쓰기 0건이다(케이스 20).
   */
  public ReadingHistorySyncResult sync(SyncReadingHistoryCommand command) {
    return DuplicateEvents.retryingOnce(() -> readingHistoryWriter.merge(command));
  }
}
