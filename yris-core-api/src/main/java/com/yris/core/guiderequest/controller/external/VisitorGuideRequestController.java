package com.yris.core.guiderequest.controller.external;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.guiderequest.dto.api.external.response.GuideRequestListResponse;
import com.yris.core.guiderequest.dto.interdomain.command.GuideRequestCommand;
import com.yris.core.guiderequest.dto.interdomain.command.HandOverGuideRequestsCommand;
import com.yris.core.guiderequest.dto.interdomain.query.GuideRequestListQuery;
import com.yris.core.guiderequest.service.GuideRequestService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 비회원 가이드 요청 경계 — 요청자는 방문자 번호 필터가 정한 번호다(쿠키 → 헤더 → 새 번호, ARCH-FDH-12 LD-26).
 *
 * <p>쿠키와 다른 번호가 헤더로 오면(쿠키 발급 전에 FE가 저장해 둔 번호) 그 번호의 요청을 먼저 지금 번호로 넘겨받는다.
 *
 * <p>번호는 사람을 증명하지 않는다. 그래서 비회원 수는 어드민에서 「참고 수」로만 보이고, 넣기·취소의 남용은 IP 단위 한도가 막는다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class VisitorGuideRequestController {

  private final GuideRequestService guideRequestService;

  @GetMapping("/v1/visitors/guide-requests")
  GuideRequestListResponse list(
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, required = false)
          UUID previousVisitorId) {
    handOverPrevious(previousVisitorId, visitorId);
    return new GuideRequestListResponse(
        guideRequestService.find(new GuideRequestListQuery(null, visitorId)).animeIds());
  }

  @PutMapping("/v1/visitors/guide-requests/{animeId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void place(
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, required = false)
          UUID previousVisitorId,
      @PathVariable long animeId) {
    handOverPrevious(previousVisitorId, visitorId);
    guideRequestService.place(new GuideRequestCommand(null, visitorId, animeId));
    UsageEvents.record(UsageEvent.of(UsageEventType.GUIDE_REQUEST).with("anime_id", animeId));
  }

  @DeleteMapping("/v1/visitors/guide-requests/{animeId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void withdraw(
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, required = false)
          UUID previousVisitorId,
      @PathVariable long animeId) {
    handOverPrevious(previousVisitorId, visitorId);
    guideRequestService.withdraw(new GuideRequestCommand(null, visitorId, animeId));
    UsageEvents.record(
        UsageEvent.of(UsageEventType.GUIDE_REQUEST_CANCEL).with("anime_id", animeId));
  }

  /**
   * 쿠키 번호와 다른 예전 번호가 헤더로 오면 그 번호의 요청을 지금 번호로 넘긴다 — 본 처리와 다른 트랜잭션으로 먼저 커밋하고, 실패해도 요청은 그대로 처리한다(회원
   * 옮기기와 같은 정책). 쿠키 발급 전에 FE 저장소의 번호로 남긴 요청이 쿠키가 생긴 뒤에도 그 브라우저에 보이게 하는 길이다. 이 경고 줄에는 번호를 싣지 않는다 —
   * 번호가 실리는 곳은 이용 사건 줄뿐이다.
   */
  private void handOverPrevious(UUID previousVisitorId, UUID visitorId) {
    if (previousVisitorId == null) {
      return;
    }
    try {
      guideRequestService.handOver(new HandOverGuideRequestsCommand(previousVisitorId, visitorId));
    } catch (RuntimeException e) {
      log.warn("비회원 가이드 요청 넘겨받기 실패 — 다음 요청에서 다시 넘긴다", e);
    }
  }
}
