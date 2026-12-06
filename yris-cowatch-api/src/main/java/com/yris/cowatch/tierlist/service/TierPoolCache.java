package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.asset.AssetUrlFactory;
import com.yris.cowatch.tierlist.repository.TierItemRepository;
import com.yris.cowatch.tierlist.repository.TierItemRepository.ItemRow;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 작품 풀 캐시 — 어드민이 직접 쓰는 {@code tier_item}을 이 서버 메모리에 든다. 이동 검증·스냅샷·반영이 같은 값을 본다.
 *
 * <p>간격이 지난 뒤 처음 읽을 때 표 전부를 다시 읽는다(작품 수가 수백 개라 한 번에 읽는다). 다시 읽기가 실패하면 옛 값을 쓰고 {@link #RETRY} 뒤 다시
 * 읽는다. 한 번도 읽지 못했으면 예외를 올린다. 다시 읽는 동안 다른 스레드는 옛 값을 쓴다.
 */
@Slf4j
@Component
class TierPoolCache {

  /** 다시 읽기가 실패했을 때 다음 시도까지. */
  static final Duration RETRY = Duration.ofSeconds(5);

  /**
   * 작품 하나.
   *
   * @param id 작품
   * @param title 제목
   * @param posterUrl 포스터 절대 주소 — 없으면 null
   * @param animeId 어드민이 이은 가이드 작품 — 없으면 null
   * @param archived 보관 작품인지(새로 놓을 수 없고, 놓인 자리에서만 보인다)
   * @param firstAiredYear 첫 방영 연도 — 없으면 null
   * @param firstAiredQuarter 첫 방영 분기(1~4) — 없으면 null
   * @param popularity 인기도(0 이상) — 없으면 null
   */
  record Item(
      long id,
      String title,
      String posterUrl,
      Long animeId,
      boolean archived,
      Integer firstAiredYear,
      Integer firstAiredQuarter,
      Integer popularity) {}

  /**
   * 한 번 읽은 작품 풀.
   *
   * @param active ACTIVE 작품, 작품 풀 순서
   * @param ordered ACTIVE·ARCHIVED 작품, 작품 풀 순서
   * @param visible ACTIVE·ARCHIVED 작품 — DELETED와 없는 작품은 빠진다
   */
  record Pool(List<Item> active, List<Item> ordered, Map<Long, Item> visible) {

    /**
     * @return 보이는 작품 — DELETED이거나 없으면 null
     */
    Item find(long itemId) {
      return visible.get(itemId);
    }
  }

  private final TierItemRepository items;
  private final AssetUrlFactory assetUrls;
  private final long refreshNanos;
  private final ReentrantLock reloading = new ReentrantLock();

  private volatile Pool pool;
  private volatile long nextReloadNanos;

  TierPoolCache(TierItemRepository items, AssetUrlFactory assetUrls, TierProperties properties) {
    this.items = items;
    this.assetUrls = assetUrls;
    this.refreshNanos = properties.poolRefresh().toNanos();
  }

  /**
   * @return 지금 작품 풀 — 간격이 지났으면 다시 읽는다
   */
  Pool pool() {
    Pool current = pool;
    if (current != null && !due()) {
      return current;
    }
    if (current == null) {
      reloading.lock();
    } else if (!reloading.tryLock()) {
      return current;
    }
    try {
      Pool latest = pool;
      if (latest != null && !due()) {
        return latest;
      }
      return reload(latest);
    } finally {
      reloading.unlock();
    }
  }

  private boolean due() {
    return System.nanoTime() - nextReloadNanos >= 0;
  }

  private Pool reload(Pool previous) {
    try {
      Pool loaded = read();
      pool = loaded;
      nextReloadNanos = System.nanoTime() + refreshNanos;
      return loaded;
    } catch (RuntimeException e) {
      if (previous == null) {
        throw e;
      }
      nextReloadNanos = System.nanoTime() + RETRY.toNanos();
      log.warn("tier item pool reload failed — keeping previous pool cause={}", e.toString());
      return previous;
    }
  }

  private Pool read() {
    List<Item> active = new ArrayList<>();
    List<Item> ordered = new ArrayList<>();
    Map<Long, Item> visible = new HashMap<>();
    for (ItemRow row : items.findAll()) {
      if ("DELETED".equals(row.status())) {
        continue;
      }
      Item item =
          new Item(
              row.id(),
              row.title(),
              assetUrls.absoluteUrl(row.posterAssetKey()),
              row.animeId(),
              "ARCHIVED".equals(row.status()),
              row.firstAiredYear(),
              row.firstAiredQuarter(),
              row.popularity());
      ordered.add(item);
      visible.put(item.id(), item);
      if (!item.archived()) {
        active.add(item);
      }
    }
    return new Pool(List.copyOf(active), List.copyOf(ordered), Map.copyOf(visible));
  }
}
