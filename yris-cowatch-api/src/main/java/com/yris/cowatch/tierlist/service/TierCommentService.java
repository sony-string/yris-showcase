package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.event.TierEventBus;
import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.security.JoinCodeHasher;
import com.yris.cowatch.tierlist.dto.interdomain.command.CreateTierCommentCommand;
import com.yris.cowatch.tierlist.dto.interdomain.command.DeleteTierCommentCommand;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierCommentsQuery;
import com.yris.cowatch.tierlist.dto.interdomain.query.TierRepliesQuery;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierCommentResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierCommentsResult;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierRepliesResult;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardRow;
import com.yris.cowatch.tierlist.repository.TierCommentRepository;
import com.yris.cowatch.tierlist.repository.TierCommentRepository.CommentRow;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 댓글 읽기·쓰기·삭제.
 *
 * <p>쓰기·삭제는 댓글 행과 수(티어표 {@code comment_count}·부모 {@code reply_count})를 한 트랜잭션에서 고친다. 새 댓글 이벤트는 커밋
 * 뒤에 낸다(롤백된 댓글 이벤트가 나가지 않게). 회원 이름 풀기·비밀번호 해시는 트랜잭션 밖에서 한다. 삭제는 이벤트를 내지 않는다.
 */
@Slf4j
@Service
public class TierCommentService {

  static final int BODY_MAX = 500;
  static final int GUEST_NAME_MAX = 20;
  static final int PASSWORD_MIN = 4;
  static final int PASSWORD_MAX = 32;
  static final int DEFAULT_PAGE_SIZE = 20;
  static final int MAX_PAGE_SIZE = 50;

  /** 새 댓글·답글 목록 한 번의 최대 수. */
  static final int MAX_BATCH = 50;

  /** 최상위 댓글마다 함께 싣는 답글 수. */
  static final int FIRST_REPLIES = 3;

  private final TierBoardRepository boards;
  private final TierCommentRepository comments;
  private final TierRateLimiter rateLimiter;
  private final JoinCodeHasher hasher;
  private final DisplayNameResolver names;
  private final TierEventBus events;
  private final TransactionTemplate transaction;

  public TierCommentService(
      TierBoardRepository boards,
      TierCommentRepository comments,
      TierRateLimiter rateLimiter,
      JoinCodeHasher hasher,
      DisplayNameResolver names,
      TierEventBus events,
      TransactionTemplate transaction) {
    this.boards = boards;
    this.comments = comments;
    this.rateLimiter = rateLimiter;
    this.hasher = hasher;
    this.names = names;
    this.events = events;
    this.transaction = transaction;
  }

  /** 최상위 댓글 한 쪽({@code before}) 또는 새 댓글({@code after}). */
  public TierCommentsResult comments(TierCommentsQuery query) {
    if (query.before() != null && query.after() != null) {
      throw new InvalidRequestException("before와 after는 함께 보낼 수 없습니다");
    }
    BoardRow board = board(query.boardId());
    List<CommentRow> rows;
    Long nextBefore = null;
    boolean hasMore = false;
    if (query.after() != null) {
      rows = comments.topLevelAfter(board.id(), query.after(), MAX_BATCH + 1);
      if (rows.size() > MAX_BATCH) {
        rows = rows.subList(0, MAX_BATCH);
        hasMore = true;
      }
    } else {
      int size = query.size() == null ? DEFAULT_PAGE_SIZE : query.size();
      if (size < 1 || size > MAX_PAGE_SIZE) {
        throw new InvalidRequestException("size 범위가 올바르지 않습니다");
      }
      rows = comments.topLevelBefore(board.id(), query.before(), size + 1);
      if (rows.size() > size) {
        rows = rows.subList(0, size);
        nextBefore = rows.getLast().id();
      }
    }
    Map<Long, List<CommentRow>> replies = new HashMap<>();
    comments
        .firstReplies(rows.stream().map(CommentRow::id).toList(), FIRST_REPLIES)
        .forEach(
            reply -> replies.computeIfAbsent(reply.parentId(), id -> new ArrayList<>()).add(reply));
    List<CommentRow> all = new ArrayList<>(rows);
    replies.values().forEach(all::addAll);
    Map<UUID, String> resolved = resolveNames(all);
    List<TierCommentResult> result =
        rows.stream()
            .map(
                row ->
                    toResult(
                        row,
                        query.memberId(),
                        resolved,
                        replies.getOrDefault(row.id(), List.of()).stream()
                            .map(reply -> toResult(reply, query.memberId(), resolved, List.of()))
                            .toList()))
            .toList();
    return new TierCommentsResult(result, nextBefore, hasMore);
  }

  /**
   * 답글 목록 — 오래된순.
   *
   * @throws TierException {@code tier-comment-not-found} — 없거나 대상이 답글이면
   */
  public TierRepliesResult replies(TierRepliesQuery query) {
    CommentRow parent =
        comments
            .findById(query.commentId())
            .filter(row -> row.parentId() == null)
            .orElseThrow(() -> new TierException(TierErrorCode.COMMENT_NOT_FOUND));
    List<CommentRow> rows = comments.repliesAfter(parent.id(), query.after(), MAX_BATCH + 1);
    boolean hasMore = rows.size() > MAX_BATCH;
    if (hasMore) {
      rows = rows.subList(0, MAX_BATCH);
    }
    Map<UUID, String> resolved = resolveNames(rows);
    return new TierRepliesResult(
        rows.stream().map(row -> toResult(row, query.memberId(), resolved, List.of())).toList(),
        hasMore);
  }

  /**
   * 댓글·답글을 쓴다.
   *
   * @return 만든 댓글
   * @throws TierException {@code tier-board-not-found} · {@code invalid-parent} · {@code
   *     rate-limited}
   */
  public TierCommentResult write(CreateTierCommentCommand command) {
    boolean member = command.memberId() != null;
    String body = TierInputs.requireText(command.body(), BODY_MAX, "body");
    String guestName =
        member ? null : TierInputs.requireText(command.guestName(), GUEST_NAME_MAX, "guestName");
    String password = member ? null : requirePassword(command.password());
    BoardRow board = board(command.boardId());
    TierProperties.Rates rates = rateLimiter.rates();
    rateLimiter.consume(
        TierRateLimiter.bucket(rates.commentVisitor(), "comment", "v", command.visitorId()),
        TierRateLimiter.bucket(
            rates.commentIp(),
            "comment",
            "ip",
            command.clientIp() == null ? "unknown" : command.clientIp()));
    String passwordHash = password == null ? null : hasher.hash(preHash(password));
    CommentRow saved =
        transaction.execute(
            status -> {
              if (command.parentId() != null) {
                CommentRow parent =
                    comments
                        .findByIdForUpdate(command.parentId())
                        .filter(
                            row ->
                                row.boardId() == board.id()
                                    && row.parentId() == null
                                    && row.deletedAt() == null)
                        .orElseThrow(() -> new TierException(TierErrorCode.INVALID_PARENT));
                comments.addReplyCount(parent.id(), 1);
              }
              CommentRow inserted =
                  comments.insert(
                      board.id(),
                      command.parentId(),
                      command.memberId(),
                      guestName,
                      passwordHash,
                      command.visitorId(),
                      body);
              boards.addCommentCount(board.id(), 1);
              return inserted;
            });
    Objects.requireNonNull(saved, "comment insert returned nothing");
    try {
      events.publish(board.boardUid(), TierEvents.Comment.of(saved.id(), saved.parentId()));
    } catch (RuntimeException e) {
      log.warn("tier comment event not published commentId={} cause={}", saved.id(), e.toString());
    }
    return toResult(saved, command.memberId(), resolveNames(List.of(saved)), List.of());
  }

  /**
   * 댓글을 지운다 — 이미 삭제된 댓글은 권한을 보지 않고 그대로 끝낸다.
   *
   * @throws TierException {@code tier-comment-not-found} · {@code not-comment-author} · {@code
   *     wrong-password} · {@code rate-limited}
   */
  public void delete(DeleteTierCommentCommand command) {
    CommentRow comment =
        comments
            .findById(command.commentId())
            .orElseThrow(() -> new TierException(TierErrorCode.COMMENT_NOT_FOUND));
    if (comment.deletedAt() != null) {
      return;
    }
    if (comment.memberId() != null) {
      if (!comment.memberId().equals(command.memberId())) {
        throw new TierException(TierErrorCode.NOT_COMMENT_AUTHOR);
      }
    } else {
      String password = requirePassword(command.password());
      rateLimiter.consume(
          TierRateLimiter.bucket(
              rateLimiter.rates().deleteAttempt(),
              "delete",
              "ip",
              (command.clientIp() == null ? "unknown" : command.clientIp()) + ":" + comment.id()));
      if (!hasher.matches(preHash(password), comment.passwordHash())) {
        throw new TierException(TierErrorCode.WRONG_PASSWORD);
      }
    }
    transaction.executeWithoutResult(
        status -> {
          if (comments.markDeleted(comment.id()) == 1) {
            boards.addCommentCount(comment.boardId(), -1);
            if (comment.parentId() != null) {
              comments.addReplyCount(comment.parentId(), -1);
            }
          }
        });
  }

  private BoardRow board(String boardId) {
    return boards
        .findByUid(TierInputs.requireBoardId(boardId))
        .orElseThrow(() -> new TierException(TierErrorCode.BOARD_NOT_FOUND));
  }

  private static String requirePassword(String password) {
    if (password == null) {
      throw new InvalidRequestException("password가 필요합니다");
    }
    int length = TierInputs.codePoints(password);
    if (length < PASSWORD_MIN || length > PASSWORD_MAX) {
      throw new InvalidRequestException("password 길이가 올바르지 않습니다");
    }
    return password;
  }

  /** BCrypt 앞의 SHA-256(16진 64자) — BCrypt 72바이트 한도와 관계없이 32자 비밀번호를 다 쓰게. */
  static String preHash(String password) {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(password.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  /** 살아 있는 회원 댓글의 작성자 이름을 한 번에 푼다 — 풀지 못한 회원은 빠진다. */
  private Map<UUID, String> resolveNames(Collection<CommentRow> rows) {
    Set<UUID> members = new HashSet<>();
    rows.forEach(
        row -> {
          if (row.memberId() != null && row.deletedAt() == null) {
            members.add(row.memberId());
          }
        });
    if (members.isEmpty()) {
      return Map.of();
    }
    Map<UUID, String> resolved = new HashMap<>();
    try {
      for (Map.Entry<UUID, DisplayName> entry : names.resolve(members).entrySet()) {
        resolved.put(entry.getKey(), entry.getValue().nickname());
      }
    } catch (RuntimeException e) {
      log.warn("tier comment names not resolved count={} cause={}", members.size(), e.toString());
    }
    return resolved;
  }

  private static TierCommentResult toResult(
      CommentRow row, UUID requester, Map<UUID, String> resolved, List<TierCommentResult> replies) {
    boolean deleted = row.deletedAt() != null;
    boolean member = row.memberId() != null;
    return new TierCommentResult(
        row.id(),
        row.parentId(),
        deleted
            ? null
            : new TierCommentResult.Author(
                member ? resolved.get(row.memberId()) : row.guestName(), member),
        deleted ? null : row.body(),
        deleted,
        !deleted && member && row.memberId().equals(requester),
        row.createdAt(),
        row.replyCount(),
        replies);
  }
}
