package com.yris.admin.banner.controller.external;

import com.yris.admin.banner.dto.api.external.request.EventListRequest;
import com.yris.admin.banner.dto.api.external.response.EventListItemResponse;
import com.yris.admin.banner.dto.interdomain.command.ReplaceEventListCommand;
import com.yris.admin.banner.dto.interdomain.result.EventListItemResult;
import com.yris.admin.banner.service.EventListService;
import com.yris.admin.common.security.AuthenticatedAdmin;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이벤트 목록 — 사용자 웹 {@code /event}에 보일 카드(메인 공지 배너의 사진 배너)와 순서·NEW 배지(core-web #179). 인증은 다른 어드민 API와
 * 같은 로그인 세션이다.
 */
@RestController
@RequiredArgsConstructor
public class EventListController {

  private final EventListService eventListService;

  /** 순서 오름차순. 배너 사진·제목·상태는 싣지 않는다 — 어드민 웹이 {@code GET /v1/main-banners}와 합친다. */
  @GetMapping("/v1/event-list")
  public List<EventListItemResponse> list() {
    return toResponses(eventListService.list());
  }

  /** 목록 통째 교체 — 배열 순서가 곧 순서(1부터), 빈 배열은 모두 빼기. 응답은 교체 뒤 목록(조회와 같은 모양)이다. */
  @PutMapping("/v1/event-list")
  public List<EventListItemResponse> replace(
      @RequestBody EventListRequest request, @AuthenticatedAdmin String actorName) {
    List<ReplaceEventListCommand.Item> items =
        request.items() == null
            ? null
            : request.items().stream()
                .map(
                    item ->
                        item == null
                            ? null
                            : new ReplaceEventListCommand.Item(item.bannerId(), item.isNew()))
                .toList();
    return toResponses(eventListService.replace(new ReplaceEventListCommand(items, actorName)));
  }

  private static List<EventListItemResponse> toResponses(List<EventListItemResult> items) {
    return items.stream()
        .map(item -> new EventListItemResponse(item.bannerId(), item.position(), item.isNew()))
        .toList();
  }
}
