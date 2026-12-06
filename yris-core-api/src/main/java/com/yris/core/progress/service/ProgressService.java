package com.yris.core.progress.service;

import com.yris.core.progress.dto.interdomain.command.DeclareProgressCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 진행도 축의 공개 진입점 (FR-5 · D-31).
 *
 * <p>여기에 트랜잭션이 없는 것은 의도다 — 중복 이벤트 흡수({@link DuplicateEvents})는 트랜잭션 경계 <b>바깥</b>에 있어야 한다. 실제 쓰기는
 * {@link ReadingHistoryWriter}가 자기 트랜잭션에서 한다.
 *
 * <p>최근 조회를 다루는 메서드가 여기 없는 것도 의도다 — 두 축은 서로를 갱신하지 않으며(D-40 · FR-8), 그 경계를 클래스로 드러낸다.
 */
@Service
@RequiredArgsConstructor
public class ProgressService {

  private final ReadingHistoryWriter readingHistoryWriter;

  /**
   * "여기까지 봤어요!" 선언 — 이벤트를 하나 추가한다(누적 · 하향 허용 — D-31).
   *
   * <p>같은 회차를 같은 시각에 두 번 선언하면(다중 탭 경합) 유니크가 막고 무시된다 — 사용자에게는 둘 다 성공이다(§6 D-9 · 케이스 30).
   */
  public void declare(DeclareProgressCommand command) {
    DuplicateEvents.ignoring(() -> readingHistoryWriter.declareProgress(command));
  }
}
