package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.result.EventListItemResult;
import com.yris.admin.crossdb.core.entity.EventListItem;
import com.yris.admin.crossdb.core.repository.EventListItemRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 이벤트 목록 조회({@code yris_core.event_list_item}) — 순서 오름차순, 배너 내용은 싣지 않는다. */
@Service
@RequiredArgsConstructor
@Transactional(transactionManager = "coreTransactionManager", readOnly = true)
public class EventListReader {

  private final EventListItemRepository itemRepository;

  /** 쓰기 경계가 교체 전후 목록을 같은 트랜잭션에서 읽을 때도 쓴다. */
  public List<EventListItemResult> items() {
    return itemRepository.findAllByOrderByPositionAsc().stream()
        .map(EventListReader::result)
        .toList();
  }

  private static EventListItemResult result(EventListItem item) {
    return new EventListItemResult(item.getBannerId(), item.getPosition(), item.isNewBadge());
  }
}
