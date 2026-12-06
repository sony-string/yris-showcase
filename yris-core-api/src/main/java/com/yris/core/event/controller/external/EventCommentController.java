package com.yris.core.event.controller.external;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.event.dto.api.external.request.EventCommentCreateRequest;
import com.yris.core.event.dto.api.external.request.EventCommentCreateRequest.GameResultRequest;
import com.yris.core.event.dto.api.external.request.EventCommentListRequest;
import com.yris.core.event.dto.api.external.response.EventCommentDeleteResponse;
import com.yris.core.event.dto.api.external.response.EventCommentListResponse;
import com.yris.core.event.dto.api.external.response.EventCommentReportResponse;
import com.yris.core.event.dto.api.external.response.EventCommentResponse;
import com.yris.core.event.dto.api.external.response.EventCommentResponse.GameResultResponse;
import com.yris.core.event.dto.interdomain.command.DeleteEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportEventCommentCommand;
import com.yris.core.event.dto.interdomain.query.EventCommentListQuery;
import com.yris.core.event.dto.interdomain.result.EventCommentPageResult;
import com.yris.core.event.dto.interdomain.result.EventCommentResult;
import com.yris.core.event.dto.interdomain.result.EventGameResult;
import com.yris.core.event.service.EventCommentService;
import jakarta.validation.Valid;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 이벤트 댓글 경계 — 이벤트 페이지마다 댓글을 단다. 읽기·쓰기·신고는 누구나, 지우기는 회원 본인만.
 *
 * <p>주소의 {@code eventKey}는 이벤트 페이지 주소의 마지막 칸이다(yris.live/event/hero-rank → {@code hero-rank}). 댓글을
 * 받는 키인지는 서비스가 보고, 아니면 404 다. 쿠루미 이벤트({@code /v1/events/kurumi/comments})는 자기 컨트롤러가 따로 맡는다 — 글자
 * 그대로의 경로가 변수 경로보다 먼저 맞으므로 이 컨트롤러로 오지 않는다.
 *
 * <p>회원이면 계정 번호, 비회원이면 방문자 번호 필터가 정한 번호(쿠키 {@code yris_vid} → 헤더 {@code X-Yris-Visitor-Id} → 새 번호)가
 * 그 사람이다 — 가이드 요청 비회원 흐름과 같은 번호다.
 *
 * <p><b>Bearer 를 실었는데 인증이 안 되면 쓰기·신고는 401 이다.</b> optional 인증은 무효 토큰을 비회원으로 떨어뜨리는데, 그대로 두면 AT 가 만료된
 * 회원의 쓰기가 「비회원인데 이름 없음」 400 이 되고, 신고는 방문자 번호로 한 번 더 세인다. 401 이어야 화면이 토큰을 갱신하고 회원으로 다시 보낸다. 목록은 읽기라
 * 막지 않는다 — 무효 토큰이면 {@code mine}만 모두 false 다.
 */
@RestController
@RequiredArgsConstructor
public class EventCommentController {

  static final String PATH = "/v1/events/{eventKey}/comments";
  static final int DEFAULT_LIMIT = 20;
  static final int GUEST_NAME_MIN = 2;
  static final int GUEST_NAME_MAX = 12;

  private static final String BEARER_PREFIX = "Bearer ";

  private final EventCommentService eventCommentService;

  @GetMapping(PATH)
  EventCommentListResponse list(
      @PathVariable String eventKey,
      @AuthenticatedUser Optional<Long> userId,
      @Valid EventCommentListRequest request) {
    EventCommentPageResult page =
        eventCommentService.list(
            new EventCommentListQuery(
                eventKey,
                request.cursor() == null ? null : Long.valueOf(request.cursor()),
                request.limit() == null ? DEFAULT_LIMIT : request.limit(),
                userId.orElse(null)));
    return new EventCommentListResponse(
        page.items().stream().map(EventCommentController::toResponse).toList(),
        page.nextCursor() == null ? null : String.valueOf(page.nextCursor()));
  }

  /**
   * 댓글을 쓴다. 회원이면 {@code guestName}을 무시하고, 비회원이면 이름이 앞뒤 공백 제거 뒤 2~12자여야 한다(아니면 400 {@code
   * invalid-request}). 게임 결과는 실려 오면 그대로 함께 남긴다.
   */
  @PostMapping(PATH)
  EventCommentResponse post(
      @PathVariable String eventKey,
      @AuthenticatedUser Optional<Long> userId,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestBody @Valid EventCommentCreateRequest request) {
    Optional<Long> member = memberOrGuest(userId, authorization);
    EventGameResult result = gameResult(request.result());
    PostEventCommentCommand command;
    if (member.isPresent()) {
      command = PostEventCommentCommand.byMember(eventKey, member.get(), request.content(), result);
    } else {
      command =
          PostEventCommentCommand.byGuest(
              eventKey, visitorId, guestName(request), request.content(), result);
    }
    return toResponse(eventCommentService.post(command));
  }

  @DeleteMapping(PATH + "/{commentId}")
  EventCommentDeleteResponse delete(
      @PathVariable String eventKey, @AuthenticatedUser Long userId, @PathVariable long commentId) {
    eventCommentService.delete(new DeleteEventCommentCommand(eventKey, commentId, userId));
    return new EventCommentDeleteResponse(commentId);
  }

  /** 신고한다 — 본문은 없다. 신고자는 회원이면 계정 번호, 비회원이면 방문자 번호다. */
  @PostMapping(PATH + "/{commentId}/reports")
  EventCommentReportResponse report(
      @PathVariable String eventKey,
      @AuthenticatedUser Optional<Long> userId,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @PathVariable long commentId) {
    Optional<Long> member = memberOrGuest(userId, authorization);
    ReportEventCommentCommand command =
        member
            .map(id -> ReportEventCommentCommand.byMember(eventKey, commentId, id))
            .orElseGet(() -> ReportEventCommentCommand.byGuest(eventKey, commentId, visitorId));
    return new EventCommentReportResponse(eventCommentService.report(command).hidden());
  }

  /** 인증된 회원이면 그 번호, Bearer 없이 왔으면 비회원(빈 값). Bearer 를 실었는데 인증이 안 됐으면 401 이다. */
  private static Optional<Long> memberOrGuest(Optional<Long> userId, String authorization) {
    if (userId.isEmpty() && authorization != null && authorization.startsWith(BEARER_PREFIX)) {
      throw new UnauthenticatedException("인증이 필요합니다.");
    }
    return userId;
  }

  private static String guestName(EventCommentCreateRequest request) {
    String name = request.guestName();
    if (name == null || name.length() < GUEST_NAME_MIN || name.length() > GUEST_NAME_MAX) {
      throw new InvalidRequestException("비회원 이름은 앞뒤 공백을 뺀 2~12자여야 합니다.");
    }
    return name;
  }

  /** 형식 검증을 마친 게임 결과 — 뜻은 화면이 읽으므로 그대로 넘긴다. */
  private static EventGameResult gameResult(GameResultRequest request) {
    return request == null ? null : new EventGameResult(request.game(), request.code());
  }

  private static EventCommentResponse toResponse(EventCommentResult result) {
    return new EventCommentResponse(
        result.id(),
        result.authorType().name(),
        result.authorName(),
        result.authorCode(),
        result.content(),
        result.createdAt(),
        result.mine(),
        result.result() == null
            ? null
            : new GameResultResponse(result.result().game(), result.result().code()));
  }
}
