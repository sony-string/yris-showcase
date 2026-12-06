package com.yris.cowatch.presence.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * 재시도 목록 — Redis에 반영하지 못한 (연결, 방) 쌍. 순서대로 꺼내고, 같은 쌍은 한 번만 들어간다. 상한을 넘기면 목록을 비우고 넘침을 알린다(부르는 쪽이
 * 재동기화로 넘어간다). 여러 스레드가 함께 쓴다.
 *
 * <p>재시도 한 차례(목록이 빈 뒤 처음 넣을 때부터 목록을 다 비울 때까지)의 시작·끝도 여기서 판정한다. 판정·전이·알림을 목록 잠금 한 번 안에서 해, 스레드가 겹쳐도
 * 시작·끝 알림이 번갈아 나오고 끝 알림은 목록이 정말 빌 때만 나온다.
 */
final class RetryPairs {

  /**
   * 쌍 하나.
   *
   * @param roomId 방
   * @param connectionId 연결
   */
  record Pair(String roomId, String connectionId) {}

  private final int maxPairs;
  private final Set<Pair> pairs = new LinkedHashSet<>();
  private boolean retrying;

  RetryPairs(int maxPairs) {
    this.maxPairs = maxPairs;
  }

  /**
   * 쌍들을 넣는다. 재시도 한 차례 중이 아니었으면 시작하고 시작 알림을 목록 잠금 안에서 부른다.
   *
   * @param started 이번에 한 차례를 시작했을 때 넣은 뒤의 쌍 수를 받는다
   * @return 상한을 넘겨 목록을 비웠으면 true
   */
  synchronized boolean addAll(List<Pair> added, IntConsumer started) {
    pairs.addAll(added);
    boolean overflow = pairs.size() > maxPairs;
    if (overflow) {
      pairs.clear();
    }
    if (!retrying) {
      retrying = true;
      started.accept(pairs.size());
    }
    return overflow;
  }

  /**
   * 목록이 비었으면 재시도 한 차례를 끝내고 끝 알림을 목록 잠금 안에서 부른다. 한 차례 중이 아니거나 쌍이 남았으면 아무것도 하지 않는다.
   *
   * @param cleared 끝 알림
   */
  synchronized void finishIfEmpty(Runnable cleared) {
    if (retrying && pairs.isEmpty()) {
      retrying = false;
      cleared.run();
    }
  }

  /**
   * @return 앞에서부터 최대 {@code batch}개(목록에서 빼지 않는다)
   */
  synchronized List<Pair> head(int batch) {
    List<Pair> head = new ArrayList<>(Math.min(batch, pairs.size()));
    for (Pair pair : pairs) {
      if (head.size() == batch) {
        break;
      }
      head.add(pair);
    }
    return head;
  }

  synchronized void remove(Pair pair) {
    pairs.remove(pair);
  }

  synchronized void clear() {
    pairs.clear();
  }

  synchronized int size() {
    return pairs.size();
  }
}
