package com.yris.core.progress.service;

import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * 동일 이벤트 중복 삽입의 흡수 (§6 D-9 · 케이스 19·30).
 *
 * <p>두 축은 append-only라 {@code UNIQUE (user_id, episode_id, created_at)} 위반은 <b>오류가 아니라 "이미 반영된
 * 이벤트"</b>다. 그래서 재시도가 아니라 무시가 기본 처리이고, 방언 분기도 필요 없다.
 *
 * <p><b>왜 트랜잭션 밖인가</b>: 제약 위반이 나면 그 트랜잭션은 이미 실패다 — 안에서 잡아도 커밋되지 않는다. 그래서 삼키는 자리는 트랜잭션 경계 바깥, 즉 진입
 * 서비스여야 한다(쓰기 트랜잭션은 {@code ReadingHistoryWriter}가 소유한다).
 *
 * <p>병합은 삼키는 대신 <b>한 번 재시도</b>한다: 병합 안에서는 중복을 미리 조회해 거르므로(같은 스냅샷 재전송이 no-op이 되는 경로 — 케이스 20) 여기까지
 * 오는 위반은 조회→INSERT 사이에 다른 요청이 같은 이벤트를 넣은 경합뿐이고, 다시 돌리면 그 사전 조회가 이번엔 잡는다.
 */
final class DuplicateEvents {

  private DuplicateEvents() {}

  /** 단건 쓰기(선언·훅) — 중복이면 쓰지 않고 성공으로 끝낸다. */
  static void ignoring(Runnable append) {
    try {
      append.run();
    } catch (DataIntegrityViolationException alreadyRecorded) {
      // 같은 (사용자, 회차, 시각)이 이미 있다 — 멱등 흡수다(§6 D-9).
    }
  }

  /** 병합 — 경합으로 진 한 번을 다시 돌린다. 두 번째도 실패하면 경합이 아닌 다른 문제라 그대로 올린다. */
  static <T> T retryingOnce(Supplier<T> merge) {
    try {
      return merge.get();
    } catch (DataIntegrityViolationException firstAttemptLost) {
      return merge.get();
    }
  }
}
