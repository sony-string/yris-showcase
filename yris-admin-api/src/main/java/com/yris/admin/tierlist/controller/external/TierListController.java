package com.yris.admin.tierlist.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.tierlist.dto.api.external.request.TierBoardUpdateRequest;
import com.yris.admin.tierlist.dto.api.external.request.TierChatReportResolveRequest;
import com.yris.admin.tierlist.dto.api.external.request.TierItemCreateRequest;
import com.yris.admin.tierlist.dto.api.external.request.TierItemOrderRequest;
import com.yris.admin.tierlist.dto.api.external.request.TierItemUpdateRequest;
import com.yris.admin.tierlist.dto.api.external.request.TierReportResolveRequest;
import com.yris.admin.tierlist.dto.api.external.response.TierBoardListResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierBoardResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierChatReportListResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierCommentListResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierItemListResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierItemResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierPosterResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierReportListResponse;
import com.yris.admin.tierlist.dto.api.external.response.TierTmdbPosterListResponse;
import com.yris.admin.tierlist.dto.interdomain.command.CreateTierItemCommand;
import com.yris.admin.tierlist.dto.interdomain.command.RenameTierBoardCommand;
import com.yris.admin.tierlist.dto.interdomain.command.UpdateTierItemCommand;
import com.yris.admin.tierlist.dto.interdomain.result.TierBoardPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierBoardResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierChatReportPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierCommentPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierItemPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierItemResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierReportPageResult;
import com.yris.admin.tierlist.service.TierBoardService;
import com.yris.admin.tierlist.service.TierChatReportService;
import com.yris.admin.tierlist.service.TierCommentService;
import com.yris.admin.tierlist.service.TierItemService;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 「콘텐츠 관리 › 티어리스트 설정」 표면 — 작품 풀(목록·추가·고치기·삭제·순서·포스터·TMDB 포스터 후보), 티어표(목록·제목 바꾸기·삭제), 댓글(목록·관리자 삭제),
 * 신고(묶음·처리), 채팅 신고(묶음·처리).
 *
 * <p>숫자 경로 ID는 {@code @Positive long}이라 양의 정수가 아니면 400 {@code invalid-request}다. 티어표는 공개 식별자({@code
 * t_…})로 찾고, 없는 값은 모양이 틀려도 404다. 쿼리는 문자열로 받아 service가 본다({@code invalid-query}). 수행자는 본문이 아니라 세션에서
 * 온다.
 */
@RestController
@RequestMapping("/v1/tier-list")
public class TierListController {

  private final TierItemService itemService;
  private final TierBoardService boardService;
  private final TierCommentService commentService;
  private final TierChatReportService chatReportService;

  public TierListController(
      TierItemService itemService,
      TierBoardService boardService,
      TierCommentService commentService,
      TierChatReportService chatReportService) {
    this.itemService = itemService;
    this.boardService = boardService;
    this.commentService = commentService;
    this.chatReportService = chatReportService;
  }

  @GetMapping("/items")
  public TierItemListResponse items(
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "q", required = false) String query,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    TierItemPageResult result = itemService.list(status, query, page, size);
    return new TierItemListResponse(
        result.items().stream().map(TierListController::item).toList(),
        result.total(),
        new TierItemListResponse.Counts(
            result.counts().all(), result.counts().active(), result.counts().archived()));
  }

  @PostMapping("/items")
  public TierItemResponse createItem(
      @RequestBody TierItemCreateRequest request, @AuthenticatedAdmin String actorName) {
    return item(
        itemService.create(
            new CreateTierItemCommand(
                request.title(),
                request.animeId(),
                request.firstAiredYear(),
                request.firstAiredQuarter(),
                request.popularity(),
                actorName)));
  }

  @PatchMapping("/items/{itemId}")
  public TierItemResponse updateItem(
      @PathVariable @Positive long itemId,
      @RequestBody TierItemUpdateRequest request,
      @AuthenticatedAdmin String actorName) {
    return item(
        itemService.update(
            new UpdateTierItemCommand(
                itemId,
                request.title(),
                request.status(),
                request.firstAiredYear(),
                request.firstAiredQuarter(),
                request.popularity(),
                actorName)));
  }

  /** 빈 본문 200. */
  @DeleteMapping("/items/{itemId}")
  public void deleteItem(
      @PathVariable @Positive long itemId, @AuthenticatedAdmin String actorName) {
    itemService.delete(itemId, actorName);
  }

  /** 빈 본문 200. */
  @PutMapping("/items/order")
  public void reorderItems(
      @RequestBody TierItemOrderRequest request, @AuthenticatedAdmin String actorName) {
    itemService.reorder(request.itemIds(), actorName);
  }

  /**
   * 파일 파트를 {@code required = false}로 받는다 — 필수로 선언하면 부재가 Spring 예외로 {@code invalid-request}가 되어
   * {@code missing-required-field}가 나가지 않는다(가이드·같이보기 커버와 같다).
   */
  @PutMapping(path = "/items/{itemId}/poster", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public TierPosterResponse uploadPoster(
      @PathVariable @Positive long itemId,
      @RequestPart(name = "file", required = false) MultipartFile file,
      @AuthenticatedAdmin String actorName) {
    return new TierPosterResponse(itemService.uploadPoster(itemId, bytesOf(file), actorName));
  }

  @GetMapping("/tmdb-posters")
  public TierTmdbPosterListResponse tmdbPosters(
      @RequestParam(name = "query", required = false) String query) {
    return new TierTmdbPosterListResponse(
        itemService.tmdbPosters(query).posters().stream()
            .map(
                poster ->
                    new TierTmdbPosterListResponse.Poster(
                        poster.url(), poster.thumbnailUrl(), poster.name()))
            .toList());
  }

  @GetMapping("/boards")
  public TierBoardListResponse boards(
      @RequestParam(name = "q", required = false) String query,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    TierBoardPageResult result = boardService.list(query, page, size);
    return new TierBoardListResponse(
        result.boards().stream().map(TierListController::board).toList(), result.total());
  }

  /** 제목 직접 입력. */
  @PatchMapping("/boards/{boardId}")
  public TierBoardResponse renameBoard(
      @PathVariable String boardId,
      @RequestBody TierBoardUpdateRequest request,
      @AuthenticatedAdmin String actorName) {
    return board(
        boardService.rename(new RenameTierBoardCommand(boardId, request.title(), actorName)));
  }

  /** 제목 간편 변경 — 본문 없음. 서버가 「멋진 티어표n」을 정한다. */
  @PostMapping("/boards/{boardId}/default-title")
  public TierBoardResponse renameBoardToDefault(
      @PathVariable String boardId, @AuthenticatedAdmin String actorName) {
    return board(boardService.renameToDefault(boardId, actorName));
  }

  /** 빈 본문 200. */
  @DeleteMapping("/boards/{boardId}")
  public void deleteBoard(@PathVariable String boardId, @AuthenticatedAdmin String actorName) {
    boardService.delete(boardId, actorName);
  }

  @GetMapping("/comments")
  public TierCommentListResponse comments(
      @RequestParam(name = "q", required = false) String query,
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    TierCommentPageResult result = commentService.list(query, status, page, size);
    return new TierCommentListResponse(
        result.comments().stream()
            .map(
                comment ->
                    new TierCommentListResponse.Comment(
                        comment.id(),
                        comment.boardId(),
                        comment.boardTitle(),
                        comment.parentId(),
                        comment.authorName(),
                        comment.member(),
                        comment.body(),
                        comment.deleted(),
                        comment.reportCount(),
                        comment.createdAt()))
            .toList(),
        result.total());
  }

  /** 관리자 삭제 — 빈 본문 200. 이미 지운 댓글도 200이다. */
  @PostMapping("/comments/{commentId}/deletion")
  public void deleteComment(
      @PathVariable @Positive long commentId, @AuthenticatedAdmin String actorName) {
    commentService.delete(commentId, actorName);
  }

  @GetMapping("/reports")
  public TierReportListResponse reports(
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    TierReportPageResult result = commentService.reports(status, page, size);
    return new TierReportListResponse(
        result.groups().stream()
            .map(
                group ->
                    new TierReportListResponse.Group(
                        group.commentId(),
                        group.boardId(),
                        group.boardTitle(),
                        group.authorName(),
                        group.member(),
                        group.body(),
                        group.deleted(),
                        group.reportCount(),
                        group.reasonCounts(),
                        group.otherReasons(),
                        group.lastReportedAt()))
            .toList(),
        result.total(),
        result.pendingTotal());
  }

  /** 신고 처리 — 빈 본문 200. */
  @PostMapping("/reports/resolve")
  public void resolveReports(
      @RequestBody TierReportResolveRequest request, @AuthenticatedAdmin String actorName) {
    commentService.resolve(request.commentId(), request.action(), actorName);
  }

  @GetMapping("/chat-reports")
  public TierChatReportListResponse chatReports(
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    TierChatReportPageResult result = chatReportService.reports(status, page, size);
    return new TierChatReportListResponse(
        result.groups().stream()
            .map(
                group ->
                    new TierChatReportListResponse.Group(
                        group.messageId(),
                        group.boardId(),
                        group.boardTitle(),
                        group.authorName(),
                        group.body(),
                        group.sentAt(),
                        group.reportCount(),
                        group.reasonCounts(),
                        group.otherReasons(),
                        group.lastReportedAt(),
                        group.resolution()))
            .toList(),
        result.total(),
        result.pendingTotal());
  }

  /** 채팅 신고 처리 — 빈 본문 200. */
  @PostMapping("/chat-reports/resolve")
  public void resolveChatReports(
      @RequestBody TierChatReportResolveRequest request, @AuthenticatedAdmin String actorName) {
    chatReportService.resolve(request.messageId(), request.action(), actorName);
  }

  private static TierItemResponse item(TierItemResult result) {
    return new TierItemResponse(
        result.id(),
        result.title(),
        result.posterUrl(),
        result.animeId(),
        result.animeTitle(),
        result.status(),
        result.sortOrder(),
        result.createdAt(),
        result.firstAiredYear(),
        result.firstAiredQuarter(),
        result.popularity());
  }

  private static TierBoardResponse board(TierBoardResult result) {
    return new TierBoardResponse(
        result.boardId(), result.title(), result.commentCount(), result.createdAt());
  }

  /** 파트가 없으면 null — «파일 없음» 판정은 service가 계약 슬러그로 낸다. */
  private static byte[] bytesOf(MultipartFile file) {
    if (file == null || file.isEmpty()) {
      return null;
    }
    try {
      return file.getBytes();
    } catch (IOException exception) {
      throw new UncheckedIOException("멀티파트 파일을 읽지 못했다", exception);
    }
  }
}
