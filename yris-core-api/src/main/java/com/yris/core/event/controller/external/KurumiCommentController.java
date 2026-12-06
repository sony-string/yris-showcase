package com.yris.core.event.controller.external;

import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.event.dto.api.external.request.KurumiCommentCreateRequest;
import com.yris.core.event.dto.api.external.request.KurumiCommentCreateRequest.GameResultRequest;
import com.yris.core.event.dto.api.external.request.KurumiCommentListRequest;
import com.yris.core.event.dto.api.external.response.KurumiCommentDeleteResponse;
import com.yris.core.event.dto.api.external.response.KurumiCommentListResponse;
import com.yris.core.event.dto.api.external.response.KurumiCommentReportResponse;
import com.yris.core.event.dto.api.external.response.KurumiCommentResponse;
import com.yris.core.event.dto.api.external.response.KurumiCommentResponse.GameResultResponse;
import com.yris.core.event.dto.interdomain.command.DeleteKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.query.KurumiCommentListQuery;
import com.yris.core.event.dto.interdomain.result.KurumiCommentPageResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentResult;
import com.yris.core.event.dto.interdomain.result.KurumiGameResult;
import com.yris.core.event.service.KurumiCommentService;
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
 * 쿠루미 이벤트 훈수 댓글 경계 — 읽기·쓰기·신고는 누구나, 지우기는 회원 본인만.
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
public class KurumiCommentController {

  static final String PATH = "/v1/events/kurumi/comments";
  static final int DEFAULT_LIMIT = 20;
  static final int GUEST_NAME_MIN = 2;
  static final int GUEST_NAME_MAX = 12;

  private static final String BEARER_PREFIX = "Bearer ";

  private final KurumiCommentService kurumiCommentService;

  @GetMapping(PATH)
  KurumiCommentListResponse list(
      @AuthenticatedUser Optional<Long> userId, @Valid KurumiCommentListRequest request) {
    KurumiCommentPageResult page =
        kurumiCommentService.list(
            new KurumiCommentListQuery(
                request.cursor() == null ? null : Long.valueOf(request.cursor()),
                request.limit() == null ? DEFAULT_LIMIT : request.limit(),
                userId.orElse(null)));
    return new KurumiCommentListResponse(
        page.items().stream().map(KurumiCommentController::toResponse).toList(),
        page.nextCursor() == null ? null : String.valueOf(page.nextCursor()));
  }

  /**
   * 댓글을 쓴다. 회원이면 {@code guestName}을 무시하고, 비회원이면 이름이 앞뒤 공백 제거 뒤 2~12자여야 한다(아니면 400 {@code
   * invalid-request}). 게임 결과는 실려 오면 그대로 함께 남긴다.
   */
  @PostMapping(PATH)
  KurumiCommentResponse post(
      @AuthenticatedUser Optional<Long> userId,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @RequestBody @Valid KurumiCommentCreateRequest request) {
    Optional<Long> member = memberOrGuest(userId, authorization);
    KurumiGameResult result = gameResult(request.result());
    PostKurumiCommentCommand command;
    if (member.isPresent()) {
      command = PostKurumiCommentCommand.byMember(member.get(), request.content(), result);
    } else {
      command =
          PostKurumiCommentCommand.byGuest(
              visitorId, guestName(request), request.content(), result);
    }
    return toResponse(kurumiCommentService.post(command));
  }

  @DeleteMapping(PATH + "/{commentId}")
  KurumiCommentDeleteResponse delete(@AuthenticatedUser Long userId, @PathVariable long commentId) {
    kurumiCommentService.delete(new DeleteKurumiCommentCommand(commentId, userId));
    return new KurumiCommentDeleteResponse(commentId);
  }

  /** 신고한다 — 본문은 없다. 신고자는 회원이면 계정 번호, 비회원이면 방문자 번호다. */
  @PostMapping(PATH + "/{commentId}/reports")
  KurumiCommentReportResponse report(
      @AuthenticatedUser Optional<Long> userId,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      @RequestAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) UUID visitorId,
      @PathVariable long commentId) {
    Optional<Long> member = memberOrGuest(userId, authorization);
    ReportKurumiCommentCommand command =
        member
            .map(id -> ReportKurumiCommentCommand.byMember(commentId, id))
            .orElseGet(() -> ReportKurumiCommentCommand.byGuest(commentId, visitorId));
    return new KurumiCommentReportResponse(kurumiCommentService.report(command).hidden());
  }

  /** 인증된 회원이면 그 번호, Bearer 없이 왔으면 비회원(빈 값). Bearer 를 실었는데 인증이 안 됐으면 401 이다. */
  private static Optional<Long> memberOrGuest(Optional<Long> userId, String authorization) {
    if (userId.isEmpty() && authorization != null && authorization.startsWith(BEARER_PREFIX)) {
      throw new UnauthenticatedException("인증이 필요합니다.");
    }
    return userId;
  }

  private static String guestName(KurumiCommentCreateRequest request) {
    String name = request.guestName();
    if (name == null || name.length() < GUEST_NAME_MIN || name.length() > GUEST_NAME_MAX) {
      throw new InvalidRequestException("비회원 이름은 앞뒤 공백을 뺀 2~12자여야 합니다.");
    }
    return name;
  }

  /** 형식 검증을 마친 게임 결과 — 게임 이름은 {@code @Pattern}이 두 값으로 좁혔다. */
  private static KurumiGameResult gameResult(GameResultRequest request) {
    return request == null
        ? null
        : new KurumiGameResult(KurumiGameResult.Game.valueOf(request.game()), request.code());
  }

  private static KurumiCommentResponse toResponse(KurumiCommentResult result) {
    return new KurumiCommentResponse(
        result.id(),
        result.authorType().name(),
        result.authorName(),
        result.authorCode(),
        result.content(),
        result.createdAt(),
        result.mine(),
        result.result() == null
            ? null
            : new GameResultResponse(result.result().game().name(), result.result().code()));
  }
}
