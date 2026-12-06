package com.yris.admin.banner.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.banner.dto.interdomain.command.ReplaceEventListCommand.Item;
import com.yris.admin.banner.exception.MainBannerException;
import com.yris.admin.banner.service.EventListRequestValidator.Entry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 이벤트 목록 저장 본문의 형태 검증 — 없음·개수 상한·비양수·NEW 값 없음·중복(core-web #179). */
class EventListRequestValidatorTest {

  @Test
  @DisplayName("순서를 그대로 지켜 돌려주고, 빈 배열은 빈 목록이다(모두 빼기)")
  void keepsOrder() {
    assertThat(EventListRequestValidator.items(List.of(new Item(9L, true), new Item(2L, false))))
        .containsExactly(new Entry(9, true), new Entry(2, false));
    assertThat(EventListRequestValidator.items(List.of())).isEmpty();
  }

  @Test
  @DisplayName("items가 없으면 400이고 field는 items다")
  void rejectsMissingItems() {
    assertInvalid(null, "items", "items is required (empty array clears)");
  }

  @Test
  @DisplayName("100개는 받고 101개는 400이다, field는 items다")
  void capsAtHundred() {
    assertThat(EventListRequestValidator.items(items(100))).hasSize(100);
    assertInvalid(items(101), "items", "items must hold at most 100 items");
  }

  @Test
  @DisplayName("bannerId 중복은 400이고 field는 두 번째로 나온 자리다")
  void rejectsDuplicate() {
    assertInvalid(
        List.of(new Item(3L, true), new Item(4L, false), new Item(3L, false)),
        "items[2].bannerId",
        "items[2].bannerId is a duplicate: 3");
  }

  @Test
  @DisplayName("항목이 null이거나 bannerId가 없거나 양수가 아니면 400, isNew가 없으면 400이다")
  void rejectsMalformedItem() {
    assertInvalid(Arrays.asList(new Item(1L, true), null), "items[1].bannerId", null);
    assertInvalid(List.of(new Item(null, true)), "items[0].bannerId", null);
    assertInvalid(List.of(new Item(0L, true)), "items[0].bannerId", null);
    assertInvalid(
        List.of(new Item(1L, null)), "items[0].isNew", "items[0].isNew must be a boolean");
  }

  private static List<Item> items(int count) {
    List<Item> items = new ArrayList<>();
    LongStream.rangeClosed(1, count).forEach(id -> items.add(new Item(id, false)));
    return items;
  }

  private static void assertInvalid(List<Item> raw, String field, String message) {
    assertThatThrownBy(() -> EventListRequestValidator.items(raw))
        .isInstanceOfSatisfying(
            MainBannerException.class,
            exception -> {
              assertThat(exception.getProperties()).containsEntry("field", field);
              if (message != null) {
                assertThat(exception).hasMessage(message);
              }
            });
  }
}
