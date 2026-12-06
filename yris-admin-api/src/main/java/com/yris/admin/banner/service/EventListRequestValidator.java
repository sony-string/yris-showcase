package com.yris.admin.banner.service;

import com.yris.admin.banner.dto.interdomain.command.ReplaceEventListCommand;
import com.yris.admin.banner.exception.MainBannerException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 이벤트 목록 저장 본문의 선검증(core-web #179). 어긋나면 400 {@code invalid-request}이고 {@code field}가 처음 어긴 칸이다 —
 * 메인 배너와 같은 형식이다({@link MainBannerRequestValidator}).
 *
 * <p>여기서는 형태(없음·개수 상한·비양수·NEW 값 없음·중복)까지 본다. 배너가 실제로 있는지·사진 배너인지는 쓰기 경계가 같은 트랜잭션에서 본다.
 */
final class EventListRequestValidator {

  /** 목록에 넣을 수 있는 카드 수 상한. */
  static final int MAX_ITEMS = 100;

  private EventListRequestValidator() {}

  /** 검증을 마친 카드 한 장 — 목록 안 자리는 리스트 순서다. */
  record Entry(long bannerId, boolean isNew) {}

  /** 빈 배열은 모두 빼기다. 돌려준 목록의 순서가 곧 저장 순서다. */
  static List<Entry> items(List<ReplaceEventListCommand.Item> raw) {
    if (raw == null) {
      throw MainBannerException.invalidRequest("items", "is required (empty array clears)");
    }
    if (raw.size() > MAX_ITEMS) {
      throw MainBannerException.invalidRequest(
          "items", "must hold at most %d items".formatted(MAX_ITEMS));
    }
    Set<Long> seen = new HashSet<>();
    List<Entry> entries = new ArrayList<>(raw.size());
    for (int i = 0; i < raw.size(); i++) {
      ReplaceEventListCommand.Item item = raw.get(i);
      String bannerIdField = field(i, "bannerId");
      if (item == null || item.bannerId() == null || item.bannerId() <= 0) {
        throw MainBannerException.invalidRequest(bannerIdField, "must be a positive identifier");
      }
      if (item.isNew() == null) {
        throw MainBannerException.invalidRequest(field(i, "isNew"), "must be a boolean");
      }
      if (!seen.add(item.bannerId())) {
        throw MainBannerException.invalidRequest(
            bannerIdField, "is a duplicate: " + item.bannerId());
      }
      entries.add(new Entry(item.bannerId(), item.isNew()));
    }
    return entries;
  }

  /** {@code items[2].bannerId} 식 칸 경로 — 쓰기 경계의 실존·종류 위반도 같은 경로를 쓴다. */
  static String field(int index, String name) {
    return "items[%d].%s".formatted(index, name);
  }
}
