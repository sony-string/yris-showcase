package com.yris.cowatch.tierlist.controller.external;

import com.yris.cowatch.common.realtime.ClientIps;
import com.yris.cowatch.common.security.AuthenticatedUser;
import com.yris.cowatch.common.usage.VisitorIds;
import com.yris.cowatch.tierlist.dto.api.external.request.CreateTierBoardRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.TierBoardsRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.UpdateTierBoardRequest;
import com.yris.cowatch.tierlist.dto.api.external.request.UpdateTierBoardSettingsRequest;
import com.yris.cowatch.tierlist.dto.api.external.response.TierBoardIdResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierBoardSettingsResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierBoardSnapshotResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierBoardTitleResponse;
import com.yris.cowatch.tierlist.dto.api.external.response.TierBoardsResponse;
import com.yris.cowatch.tierlist.dto.interdomain.command.CreateTierBoardCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.UpdateTierBoardSettingsCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.UpdateTierBoardTitleCommand;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierBoardSnapshotQuery;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierBoardsQuery;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierBoardSettingsResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierBoardSnapshotResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierBoardsResult;
import com.yris.cowatch.tierlist.service.TierBoardService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ExtendedServletRequestDataBinder;

/**
 * 티어표 만들기·목록·스냅샷·제목. 주인은 계정이 먼저이고, 계정이 없는 티어표만 방문자 번호({@code X-Yris-Visitor-Id})로 가린다(LD-17). 회원
 * 토큰은 선택이다 — 없으면 비회원, 왔는데 무효면 401이고, 같이보기 비회원 토큰은 403 {@code member-required}다.
 *
 * <p>모든 200 응답에 {@code Cache-Control: no-store}를 싣는다(오류 응답은 공통 예외 처리기가 싣는다). 목록 조건은 쿼리 파라미터에서만 받는다
 * — 레코드 바인딩은 같은 이름의 요청 헤더까지 읽는다.
 */
@RestController
public class TierBoardController {

  private final TierBoardService boardService;

  public TierBoardController(TierBoardService boardService) {
    this.boardService = boardService;
  }

  /** 요청 헤더를 바인딩 대상에서 뺀다. */
  @InitBinder
  void ignoreHeaders(WebDataBinder binder) {
    if (binder instanceof ExtendedServletRequestDataBinder servletBinder) {
      servletBinder.setHeaderPredicate(name -> false);
    }
  }

  /** 티어표를 만든다 — 회원 토큰이 있으면 주인 계정을 채운다. */
  @PostMapping("/v1/tier-boards")
  public ResponseEntity<TierBoardIdResponse> create(
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @Valid @RequestBody CreateTierBoardRequest body,
      HttpServletRequest request) {
    String boardId =
        boardService.create(
            new CreateTierBoardCommand(
                VisitorIds.require(visitorId), memberId, clientIp(request), body.title()));
    return ok(new TierBoardIdResponse(boardId));
  }

  /** 목록 한 쪽 — {@code mine=true}면 요청자가 주인인 티어표만. */
  @GetMapping("/v1/tier-boards")
  public ResponseEntity<TierBoardsResponse> list(
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @Valid TierBoardsRequest request) {
    boolean mine = Boolean.TRUE.equals(request.mine());
    TierBoardsResult result =
        boardService.list(
            new TierBoardsQuery(
                request.sort(),
                request.q(),
                request.cursor(),
                request.size(),
                mine ? memberId : null,
                mine ? ownerVisitorId(memberId, visitorId) : null));
    return ok(
        new TierBoardsResponse(
            result.boards().stream()
                .map(
                    board ->
                        new TierBoardsResponse.Board(
                            board.listId(),
                            board.boardId(),
                            board.title(),
                            board.isPrivate(),
                            board.viewerCount(),
                            board.likeCount(),
                            board.commentCount(),
                            board.lastActiveAt(),
                            board.createdAt(),
                            board.preview().stream()
                                .map(
                                    preview ->
                                        new TierBoardsResponse.Preview(
                                            preview.tier(), preview.posterUrls()))
                                .toList()))
                .toList(),
            result.nextCursor()));
  }

  /** 스냅샷 — 방문자 번호는 선택이고, 형식이 틀리면 없는 것으로 본다. */
  @GetMapping("/v1/tier-boards/{boardId}")
  public ResponseEntity<TierBoardSnapshotResponse> snapshot(
      @PathVariable String boardId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId) {
    TierBoardSnapshotResult result =
        boardService.snapshot(
            new TierBoardSnapshotQuery(
                boardId, memberId, VisitorIds.parse(visitorId).orElse(null)));
    return ok(
        new TierBoardSnapshotResponse(
            result.boardId(),
            result.title(),
            result.isMine(),
            result.isPrivate(),
            result.isLocked(),
            result.likeCount(),
            result.liked(),
            result.commentCount(),
            result.viewerCount(),
            result.createdAt(),
            result.epoch(),
            result.seq(),
            result.items().stream()
                .map(
                    item ->
                        new TierBoardSnapshotResponse.Item(
                            item.id(),
                            item.title(),
                            item.posterUrl(),
                            item.animeId(),
                            item.archived(),
                            item.firstAiredYear(),
                            item.firstAiredQuarter(),
                            item.popularity()))
                .toList(),
            result.placements().stream()
                .map(
                    placement ->
                        new TierBoardSnapshotResponse.Placement(
                            placement.itemId(), placement.tier(), placement.key(), placement.seq()))
                .toList()));
  }

  /** 제목을 바꾼다 — 주인만. */
  @PatchMapping("/v1/tier-boards/{boardId}")
  public ResponseEntity<TierBoardTitleResponse> updateTitle(
      @PathVariable String boardId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @Valid @RequestBody UpdateTierBoardRequest body) {
    String title =
        boardService.updateTitle(
            new UpdateTierBoardTitleCommand(
                boardId, memberId, ownerVisitorId(memberId, visitorId), body.title()));
    return ok(new TierBoardTitleResponse(title));
  }

  /** 비공개·잠금을 바꾼다 — 주인만. 안 보낸 값은 그대로 둔다. */
  @PatchMapping("/v1/tier-boards/{boardId}/settings")
  public ResponseEntity<TierBoardSettingsResponse> updateSettings(
      @PathVariable String boardId,
      @AuthenticatedUser(required = false, guestAllowed = false) UUID memberId,
      @RequestHeader(value = VisitorIds.HEADER, required = false) String visitorId,
      @RequestBody UpdateTierBoardSettingsRequest body) {
    TierBoardSettingsResult saved =
        boardService.updateSettings(
            new UpdateTierBoardSettingsCommand(
                boardId,
                memberId,
                ownerVisitorId(memberId, visitorId),
                body.isPrivate(),
                body.isLocked()));
    return ok(new TierBoardSettingsResponse(saved.isPrivate(), saved.isLocked()));
  }

  /** 주인을 가르는 방문자 번호 — 회원이면 없어도 되고, 비회원이면 필수다. */
  private static UUID ownerVisitorId(UUID memberId, String visitorId) {
    return memberId == null
        ? VisitorIds.require(visitorId)
        : VisitorIds.parse(visitorId).orElse(null);
  }

  static String clientIp(HttpServletRequest request) {
    return ClientIps.resolve(request.getHeader("X-Forwarded-For"), request.getRemoteAddr());
  }

  static <T> ResponseEntity<T> ok(T body) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
  }
}
