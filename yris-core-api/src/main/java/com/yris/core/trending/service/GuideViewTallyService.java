package com.yris.core.trending.service;

import com.yris.core.trending.dto.interdomain.command.GuideViewTallyCommand;
import com.yris.core.trending.repository.GuideViewTallyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 가이드 조회 집계의 공개 진입점 — 가이드 조회가 정상 응답으로 끝날 때 부른다(SPEC-FDH-401 §3).
 *
 * <p><b>best-effort</b>다. 집계 실패가 가이드 응답을 실패시키면 안 되므로(NFR-1) 여기서 삼킨다 — 최근 조회 기록({@code
 * RecentViewService})과 같은 자리다. 트랜잭션을 열지 않는다: 문장 하나라 묶을 것이 없고, 호출자도 트랜잭션 밖이라 실패가 다른 쓰기를 오염시키지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GuideViewTallyService {

  private final GuideViewTallyRepository guideViewTallyRepository;

  /** 경고 줄에는 보는 사람 번호를 싣지 않는다(NFR-6). */
  public void record(GuideViewTallyCommand command) {
    try {
      guideViewTallyRepository.insert(command.animeId(), command.viewerKey());
    } catch (RuntimeException e) {
      log.warn("가이드 조회 집계 실패 — 조회는 그대로 낸다: animeId={}", command.animeId(), e);
    }
  }
}
