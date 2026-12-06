package com.yris.core.progress.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;

import com.yris.core.progress.dto.interdomain.command.RecentViewRecordCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 최근 조회 훅의 best-effort 계약 — 실패가 호출자로 새지 않는지가 요점이다(케이스 12 · ARCH §5).
 *
 * <p>재시도 테스트가 없다: 누적 이벤트 로그로 바뀌면서 중복 이벤트는 "다시 시도할 경합"이 아니라 <b>이미 반영된 이벤트</b>가 됐고(§6 D-9), 훅은 한 번
 * 호출하고 실패하면 그대로 삼킨다.
 */
@ExtendWith(MockitoExtension.class)
class RecentViewServiceTest {

  private static final RecentViewRecordCommand COMMAND = new RecentViewRecordCommand(1L, 42L);

  @Mock private ReadingHistoryWriter readingHistoryWriter;

  @InjectMocks private RecentViewService recentViewService;

  @Nested
  @DisplayName("기록 실패")
  class RecordingFailure {

    @Test
    @DisplayName("무효 회차 id의 쓰기 실패를 삼키고 호출자에게 전파하지 않는다")
    void swallowsResolutionFailure() {
      // 가이드 조회를 처리하던 호출자가 이 실패로 500이 되면 FR-7의 best-effort가 깨진다(케이스 13).
      willThrow(new IllegalStateException("FK 위반"))
          .given(readingHistoryWriter)
          .recordRecentView(any());

      assertThatCode(() -> recentViewService.record(COMMAND)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("동일 이벤트 중복도 삼키고 재시도하지 않는다")
    void swallowsDuplicateEventWithoutRetry() {
      willThrow(new DataIntegrityViolationException("동일 이벤트"))
          .given(readingHistoryWriter)
          .recordRecentView(any());

      assertThatCode(() -> recentViewService.record(COMMAND)).doesNotThrowAnyException();
      // 유니크 위반은 "이미 그 조회가 기록돼 있다"는 뜻이라 다시 넣을 이유가 없다(§6 D-9).
      then(readingHistoryWriter).should(times(1)).recordRecentView(any());
    }

    @Test
    @DisplayName("Error는 삼키지 않고 그대로 올린다")
    void doesNotSwallowError() {
      // 잡는 대상은 RuntimeException뿐이다 — 진짜 죽어야 할 상황(OOM 등)까지 숨기지 않는다.
      willThrow(new OutOfMemoryError("죽어야 할 상황"))
          .given(readingHistoryWriter)
          .recordRecentView(any());

      assertThatThrownBy(() -> recentViewService.record(COMMAND))
          .isInstanceOf(OutOfMemoryError.class);
    }
  }

  @Nested
  @DisplayName("정상 기록")
  class Success {

    @Test
    @DisplayName("쓰기를 한 번만 위임한다")
    void delegatesOnce() {
      recentViewService.record(COMMAND);

      then(readingHistoryWriter).should().recordRecentView(COMMAND);
    }
  }
}
