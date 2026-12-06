package com.yris.admin.blocklayout.service;

import com.yris.admin.blocklayout.dto.interdomain.command.PublishBlockLayoutCommand;
import com.yris.admin.blocklayout.exception.BlockLayoutException;
import com.yris.admin.crossdb.core.entity.BlockType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 반영 요청 검증 — <strong>어휘와 순서를 지키는 유일한 자리</strong>.
 *
 * <p><strong>저장을 막는 것은 이 검증이 아니라 타입이다.</strong> 항목 엔티티의 필드가 {@link BlockType}이라 어휘 밖 값을 넣는 코드는 애초에
 * 컴파일되지 않는다. 이 검증이 지는 것은 그 앞의 경계다 — 요청 본문은 문자열로 들어오고, {@link BlockType#tryFrom}이 {@code Optional}을
 * 돌려주므로 어휘 밖 값이 {@code 500}이 아니라 {@code 400}이 된다. {@code valueOf}로 바꾸면 예외가 서버 오류로 나가고, 게다가 상수
 * 이름({@code CLUE_BOARD})을 받아 주고 계약값({@code clue-board})을 거절해 정확히 반대로 동작한다.
 *
 * <p>데이터베이스는 이 컬럼을 지키지 않는다 — 값 목록 없는 {@code varchar}이고 허용값 판정을 앱 레이어에 두는 것이 백엔드 공통 규약이다. 그래서
 * <strong>애플리케이션을 거치지 않고 들어온 값</strong>(시드·수기 질의·다른 서비스)은 아무도 막지 않는다.
 *
 * <p><strong>애노테이션 검증에 맡기지 않는다.</strong> 프레임워크가 만든 4xx는 오류 카탈로그의 슬러그를 달지 못하고, 화면은 슬러그로 문구를 고르므로 그
 * 순간 사유 표시가 사라진다.
 *
 * <p>어느 규칙을 어겨도 <strong>요청 전체가 거절된다.</strong> 반영은 층 단위 전량 교체라 절반만 받아들이면 어드민이 보낸 적 없는 구성이 사용자에게 나간다.
 */
final class BlockLayoutRequestValidator {

  private BlockLayoutRequestValidator() {}

  /**
   * 요청 항목을 검증해 저장 가능한 형태로 돌려준다.
   *
   * <p>순서로 정렬해 돌려준다 — 저장되는 값은 자리 번호라 순서가 결과를 바꾸지 않지만, 삽입 순서가 요청 순서에 좌우되면 같은 구성이 요청마다 다른 문장 순서로 나가
   * 진단이 어려워진다.
   *
   * @throws BlockLayoutException 항목이 없거나, 어휘 밖이거나, 중복이거나, 자리 번호가 1부터 빠짐없이 이어지지 않으면
   */
  static List<PlacedBlock> validate(PublishBlockLayoutCommand command) {
    if (command == null || command.items() == null) {
      throw BlockLayoutException.invalidRequest("items is required — send an empty array to clear");
    }

    List<PlacedBlock> validated = new ArrayList<>(command.items().size());
    Set<BlockType> seen = new LinkedHashSet<>();
    for (PublishBlockLayoutCommand.Item item : command.items()) {
      validated.add(new PlacedBlock(blockTypeOf(item), displayOrderOf(item)));
    }
    for (PlacedBlock item : validated) {
      if (!seen.add(item.blockType())) {
        throw BlockLayoutException.invalidRequest(
            "blockType '%s' appears more than once".formatted(item.blockType().code()));
      }
    }
    requireContiguousOrders(validated);
    return validated.stream().sorted(Comparator.comparingInt(PlacedBlock::displayOrder)).toList();
  }

  private static BlockType blockTypeOf(PublishBlockLayoutCommand.Item item) {
    if (item == null || item.blockType() == null) {
      throw BlockLayoutException.invalidRequest("items[].blockType is required");
    }
    return BlockType.tryFrom(item.blockType())
        .orElseThrow(
            () ->
                BlockLayoutException.invalidRequest(
                    "unknown blockType '%s'".formatted(item.blockType())));
  }

  private static int displayOrderOf(PublishBlockLayoutCommand.Item item) {
    if (item.displayOrder() == null) {
      throw BlockLayoutException.invalidRequest("items[].displayOrder is required");
    }
    return item.displayOrder();
  }

  /**
   * 자리 번호는 1부터 항목 수까지 빠짐없이 이어진다.
   *
   * <p>빈 자리를 허용하면 순서를 바꾸는 쪽이 매번 「빈 자리를 어떻게 메울 것인가」를 따져야 해서 조작 규칙이 복잡해진다. 중복도 같은 이유로 막는다 — 같은 자리에 둘이
   * 서면 어느 쪽이 먼저인지가 조회 순서로 갈린다.
   *
   * <p>중복을 먼저 본다. 값을 집합에 모아 빠진 번호만 찾으면 중복도 「어떤 번호가 없다」로 걸리기는 하지만, 그 문면은 실제로 고쳐야 할 자리를 가리키지 못한다.
   */
  private static void requireContiguousOrders(List<PlacedBlock> items) {
    Set<Integer> orders = new LinkedHashSet<>();
    for (PlacedBlock item : items) {
      if (!orders.add(item.displayOrder())) {
        throw BlockLayoutException.invalidRequest(
            "displayOrder %d appears more than once".formatted(item.displayOrder()));
      }
    }
    for (int expected = 1; expected <= items.size(); expected++) {
      if (!orders.contains(expected)) {
        throw BlockLayoutException.invalidRequest(
            "displayOrder must run 1..%d without gaps, but %d is missing"
                .formatted(items.size(), expected));
      }
    }
  }
}
