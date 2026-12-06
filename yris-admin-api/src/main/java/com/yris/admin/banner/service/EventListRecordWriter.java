package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.command.ReplaceEventListCommand;
import com.yris.admin.banner.dto.interdomain.result.EventListItemResult;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.banner.service.EventListRequestValidator.Entry;
import com.yris.admin.crossdb.core.entity.EventListItem;
import com.yris.admin.crossdb.core.entity.MainBanner;
import com.yris.admin.crossdb.core.repository.EventListItemRepository;
import com.yris.admin.crossdb.core.repository.MainBannerRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 이벤트 목록의 {@code yris_core} 쓰기 경계 — 크로스 DB 쓰기는 별도 빈이어야 프록시가 경계를 만든다.
 *
 * <p>저장은 목록을 통째로 지우고 다시 넣는다(한 트랜잭션). 없는 배너·사진 배너가 아닌 배너가 하나라도 있으면 400이고 아무것도 바꾸지 않는다. 배너의 게시 기간은 보지
 * 않는다 — 종료된 배너도 빼기 전까지 카드로 남는다. 감사 기록은 이 경계 밖(커밋 뒤)에서 상위 계층이 남긴다({@link
 * com.yris.admin.audit.service.AuditRecorder}).
 *
 * <p>두 운영자가 동시에 저장하면 나중 저장이 이긴다 — 메인 배너 칸 순서와 같이 잠금을 두지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager")
public class EventListRecordWriter {

  private final EventListItemRepository itemRepository;
  private final MainBannerRepository bannerRepository;
  private final EventListReader reader;

  /** 교체 전후 목록 — 감사 요지의 재료다. */
  record ReplaceOutcome(List<EventListItemResult> before, List<EventListItemResult> after) {}

  public ReplaceOutcome replace(List<ReplaceEventListCommand.Item> rawItems) {
    List<Entry> entries = EventListRequestValidator.items(rawItems);
    Map<Long, MainBanner> banners =
        bannerRepository.findAllById(entries.stream().map(Entry::bannerId).toList()).stream()
            .collect(Collectors.toMap(MainBanner::getId, Function.identity()));
    for (int i = 0; i < entries.size(); i++) {
      long bannerId = entries.get(i).bannerId();
      MainBanner banner = banners.get(bannerId);
      String field = EventListRequestValidator.field(i, "bannerId");
      if (banner == null) {
        throw MainBannerException.invalidRequest(field, "is an unknown banner: " + bannerId);
      }
      if (!MainBanner.KIND_IMAGE.equals(banner.getKind())) {
        throw MainBannerException.invalidRequest(field, "is not an image banner: " + bannerId);
      }
    }
    List<EventListItemResult> before = reader.items();
    itemRepository.deleteList();
    List<EventListItem> items = new ArrayList<>(entries.size());
    for (int i = 0; i < entries.size(); i++) {
      Entry entry = entries.get(i);
      items.add(EventListItem.at(entry.bannerId(), i + 1, entry.isNew()));
    }
    itemRepository.saveAllAndFlush(items);
    return new ReplaceOutcome(before, reader.items());
  }
}
