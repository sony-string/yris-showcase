package com.yris.cowatch.tierlist.controller.external;

import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.common.usage.VisitorIds;
import com.yris.cowatch.tierlist.dto.api.external.request.CreateTierCommentRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.DeleteTierCommentRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.ReportTierCommentRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.TierCommentsRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.TierRepliesRequest;
import com.yris.cowatch.tierlist.dto.api.external.response.TierCommentPageResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierCommentResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierNewCommentsResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierRepliesResponse;
import com.yris.cowatch.tierlist.dto.interdomain.command.CreateTierCommentCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.DeleteTierCommentCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.ReportTierCommentCommand;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierCommentsQuery;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierRepliesQuery;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierCommentResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierCommentsResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierRepliesResult;
import com.yris.cowatch.tierlist.service.TierCommentService;
import com.yris.cowatch.tierlist.service.TierReportService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder;

/**
 * 티어표 댓글·답글·삭제·신고. 회원 토큰은 선택이다 — 없으면 비회원, 왔는데 무효면 401이다. 같이보기 비회원 토큰은 티어표의 회원이 아니라 403 {@code
 * member-required}다(웹은 티어표 요청에 회원 토큰만 싣는다).
 *
 * <p>모든 200 응답에 {@code Cache-Control: no-store}를 싣는다. 삭제·신고의 본문은 {@code {}}다.
 */
@RestController
public class TierCommentController {

  private final TierCommentService commentService;
  private final TierReportService reportService;

  public TierCommentController(TierCommentService commentService, TierReportService reportService) {
    this.commentService = commentService;
    this.reportService = reportService;
  }

  /** 요청 헤더를 바인딩 대상에서 뺀다. */
  @InitBinder
  void ignoreHeaders(WebDataBinder binder) {
    if (binder instanceof ExtendedServletRequestDataBinder servletBinder) {
      servletBinder.setHeaderPredicate(name -> false);
    }
  }

  /** 최상위 댓글 한 쪽({@code ?before=}) 또는 새 댓글({@code ?after=}). */
  @GetMapping("/v1/tier-boards/{boardId}/comments")
  public ResponseEntity<?> comments(
      @PathVariable String boardId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @Valid TierCommentsRequest request) {
    TierCommentsResult result =
        commentService.comments(
            new TierCommentsQuery(
                boardId, memberId, request.before(), request.after(), request.size()));
    List<TierCommentResponse> comments = toResponses(result.comments());
    if (request.after() != null) {
      return TierBoardController.ok(new TierNewCommentsResponse(comments, result.hasMore()));
    }
    return TierBoardController.ok(new TierCommentPageResponse(comments, result.nextBefore()));
  }

  /** 댓글·답글을 쓴다 — 회원 토큰이 있으면 회원, 없으면 비회원. */
  @PostMapping("/v1/tier-boards/{boardId}/comments")
  public ResponseEntity<TierCommentResponse> write(
      @PathVariable String boardId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @Valid @RequestBody CreateTierCommentRequest body,
      HttpServletRequest request) {
    TierCommentResult result =
        commentService.write(
            new CreateTierCommentCommand(
                boardId,
                memberId,
                VisitorIds.parse(visitorId).orElse(null),
                TierBoardController.clientIp(request),
                body.parentId(),
                body.body(),
                body.guestName(),
                body.password()));
    return TierBoardController.ok(toResponse(result));
  }

  /** 답글 목록 — 오래된순. */
  @GetMapping("/v1/tier-comments/{commentId}/replies")
  public ResponseEntity<TierRepliesResponse> replies(
      @PathVariable long commentId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @Valid TierRepliesRequest request) {
    TierRepliesResult result =
        commentService.replies(new TierRepliesQuery(commentId, memberId, request.after()));
    return TierBoardController.ok(
        new TierRepliesResponse(toResponses(result.replies()), result.hasMore()));
  }

  /** 댓글을 지운다 — 회원 댓글은 작성자 회원만, 비회원 댓글은 비밀번호가 맞을 때만. */
  @PostMapping("/v1/tier-comments/{commentId}/deletion")
  public ResponseEntity<Map<String, Object>> delete(
      @PathVariable long commentId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestBody(required = false) DeleteTierCommentRequest body,
      HttpServletRequest request) {
    commentService.delete(
        new DeleteTierCommentCommand(
            commentId,
            memberId,
            TierBoardController.clientIp(request),
            body == null ? null : body.password()));
    return TierBoardController.ok(Map.of());
  }

  /** 댓글을 신고한다 — 형식이 맞으면 결과와 관계없이 200 {@code {}}. */
  @PostMapping("/v1/tier-comments/{commentId}/reports")
  public ResponseEntity<Map<String, Object>> report(
      @PathVariable long commentId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @Valid @RequestBody ReportTierCommentRequest body) {
    reportService.report(
        new ReportTierCommentCommand(
            commentId,
            memberId,
            VisitorIds.parse(visitorId).orElse(null),
            body.reason(),
            body.reasonText()));
    return TierBoardController.ok(Map.of());
  }

  private static List<TierCommentResponse> toResponses(List<TierCommentResult> results) {
    return results.stream().map(TierCommentController::toResponse).toList();
  }

  private static TierCommentResponse toResponse(TierCommentResult result) {
    return new TierCommentResponse(
        result.id(),
        result.parentId(),
        result.author() == null
            ? null
            : new TierCommentResponse.Author(result.author().name(), result.author().member()),
        result.body(),
        result.deleted(),
        result.mine(),
        result.createdAt(),
        result.replyCount(),
        toResponses(result.replies()));
  }
}
