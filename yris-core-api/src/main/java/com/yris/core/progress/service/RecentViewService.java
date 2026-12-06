package com.yris.core.progress.service;

import com.yris.core.progress.dto.interdomain.command.RecentViewRecordCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 최근 조회 축의 공개 진입점 — <b>외부 API가 아니라 내부 훅</b>이다 (FR-7 · ARCH §5 내부 훅).
 *
 * <p>호출자는 가이드 콘텐츠 조회를 처리하는 도메인이며(D-16 룰 ⑤), 조회가 성공 응답으로 끝나는 시점에 부른다(§6 D-7). 그 API는 아직 미착수라 현재 호출자가
 * 없다 — 이 슬라이스는 피호출자와 계약까지 완결한다(ARCH §11).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecentViewService {

  private final ReadingHistoryWriter readingHistoryWriter;

  /**
   * 최근 조회를 기록한다 — <b>best-effort</b>. 실패해도 호출자에게 전파하지 않는다 (ARCH §5).
   *
   * <p>기록 실패가 가이드 조회 응답을 실패시켜서는 안 된다. 삼키는 자리를 <b>호출자가 아니라 여기</b>로 둔 것은 2026-07-22 택일이다 — 호출자는 그냥
   * 부르기만 하면 계약이 성립하고, 미착수 호출자가 규약을 어겨 조회가 500으로 새는 표면이 없다. 대가는 호출자가 실패를 알 수 없다는 것인데, 현 요구에 재시도·보상
   * 경로가 없다.
   *
   * <p>삼키는 대상에는 <b>회차 해석 실패</b>(케이스 13)와 <b>동일 이벤트 중복</b>(§6 D-9)이 함께 들어온다 — 둘 다 조회 응답을 실패시킬 이유가
   * 아니다.
   *
   * <p>{@code RuntimeException}만 잡는다 — 검사 예외는 이 경로에 없고, {@code Error}까지 삼키면 진짜 죽어야 할 상황(OOM 등)을
   * 숨긴다.
   */
  public void record(RecentViewRecordCommand command) {
    try {
      readingHistoryWriter.recordRecentView(command);
    } catch (RuntimeException recordingFailed) {
      log.warn(
          "최근 조회 기록에 실패했습니다(무시하고 조회는 계속): userId={}, episodeId={}",
          command.userId(),
          command.episodeId(),
          recordingFailed);
    }
  }
}
