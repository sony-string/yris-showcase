package com.yris.core.guiderequest.controller.external;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.guiderequest.dto.api.external.response.GuideRequestListResponse;
import com.yris.core.guiderequest.dto.interdomain.command.GuideRequestCommand;
import com.yris.core.guiderequest.dto.interdomain.command.MergeGuideRequestsCommand;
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
 * 회원 가이드 요청 경계.
 *
 * <p>넣기·취소가 {@code PUT}·{@code DELETE} 인 것은 둘 다 멱등이기 때문이다 — 같은 요청을 몇 번 보내도 결과가 같다는 것을 메서드가 말한다.
 *
 * <p>세 요청 모두 처리 전에 그 브라우저의 비회원 요청을 계정으로 옮긴다(ARCH-FDH-12 LD-26). 방문자 번호 쿠키는 로그인 뒤에도 남으므로 회원의 다음 요청이
 * 언제나 옮길 기회다 — 옮기기 엔드포인트와 FE 호출이 따로 없다. 인증을 방문자 번호보다 먼저 본다(인자 순서).
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class GuideRequestController {

  private final GuideRequestService guideRequestService;

  @GetMapping("/v1/guide-requests")
  GuideRequestListResponse list(
      @AuthenticatedUser Long userId,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, required = false)
          UUID previousVisitorId) {
    adoptVisitorRequests(userId, visitorId, previousVisitorId);
    return new GuideRequestListResponse(
        guideRequestService.find(new GuideRequestListQuery(userId, null)).animeIds());
  }

  @PutMapping("/v1/guide-requests/{animeId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void place(
      @AuthenticatedUser Long userId,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, required = false)
          UUID previousVisitorId,
      @PathVariable long animeId) {
    adoptVisitorRequests(userId, visitorId, previousVisitorId);
    guideRequestService.place(new GuideRequestCommand(userId, null, animeId));
    UsageEvents.record(UsageEvent.of(UsageEventType.GUIDE_REQUEST).with("anime_id", animeId));
  }

  @DeleteMapping("/v1/guide-requests/{animeId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void withdraw(
      @AuthenticatedUser Long userId,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.PREVIOUS_VISITOR_ID_ATTRIBUTE, required = false)
          UUID previousVisitorId,
      @PathVariable long animeId) {
    adoptVisitorRequests(userId, visitorId, previousVisitorId);
    guideRequestService.withdraw(new GuideRequestCommand(userId, null, animeId));
    UsageEvents.record(
        UsageEvent.of(UsageEventType.GUIDE_REQUEST_CANCEL).with("anime_id", animeId));
  }

  /**
   * 옮기기는 본 처리와 다른 트랜잭션으로 먼저 커밋한다. 실패해도 요청은 그대로 처리한다 — 다음 회원 요청이 다시 옮긴다(챗봇 대화 옮기기와 같은 정책). 쿠키 번호와 다른
   * 예전 번호가 헤더로 왔으면 그 번호의 요청도 옮긴다. 이 경고 줄에는 번호를 싣지 않는다 — 번호가 실리는 곳은 이용 사건 줄뿐이다.
   */
  private void adoptVisitorRequests(long userId, UUID visitorId, UUID previousVisitorId) {
    try {
      guideRequestService.merge(new MergeGuideRequestsCommand(userId, visitorId));
      if (previousVisitorId != null) {
        guideRequestService.merge(new MergeGuideRequestsCommand(userId, previousVisitorId));
      }
    } catch (RuntimeException e) {
      log.warn("비회원 가이드 요청 옮기기 실패 — 다음 회원 요청에서 다시 옮긴다: userId={}", userId, e);
    }
  }
}
