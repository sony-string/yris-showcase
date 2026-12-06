package com.yris.admin.tierlist.service;

import com.yris.admin.crossdb.cowatch.entity.TierBoard;
import com.yris.admin.crossdb.cowatch.entity.TierChatReport;
import com.yris.admin.crossdb.cowatch.entity.TierComment;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Resolution;
import com.yris.admin.crossdb.cowatch.entity.TierItem;
import com.yris.admin.crossdb.cowatch.repository.TierBoardRepository;
import com.yris.admin.crossdb.cowatch.repository.TierChatReportRepository;
import com.yris.admin.crossdb.cowatch.repository.TierCommentReportRepository;
import com.yris.admin.crossdb.cowatch.repository.TierCommentRepository;
import com.yris.admin.crossdb.cowatch.repository.TierItemRepository;
import com.yris.admin.tierlist.exception.TierListException;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 티어리스트 설정의 {@code yris_cowatch} 쓰기 경계 — 요청 하나가 트랜잭션 하나다.
 *
 * <p>외부 호출(이미지 저장소)·{@code yris_core} 읽기·감사 기록은 여기 없다. 저장소 업로드와 core 읽기는 트랜잭션 밖에서 끝나 있고, 감사 기록은 커밋
 * 뒤 흐름 빈이 남긴다({@code AuditRecorder}는 트랜잭션 안에서 부르면 시끄럽게 실패한다).
 *
 * <p>작품·티어표 쓰기는 그 행을 먼저 잠근다. 두 어드민이 같은 작품을 동시에 고쳐도 차례로 저장되고, 한쪽이 바꾼 칸을 다른 쪽이 옛 값으로 덮지 않는다.
 */
@Service
@Transactional(transactionManager = "cowatchTransactionManager")
public class TierListWriter {

  /** DELETED 아닌 상태 — 목록·순서의 모집단이다. */
  static final List<TierItem.Status> LIVE =
      List.of(TierItem.Status.ACTIVE, TierItem.Status.ARCHIVED);

  /** 간편 변경 제목의 앞부분 — 뒤에 전체 공통 번호를 띄우지 않고 붙인다(「멋진 티어표12」). */
  static final String DEFAULT_BOARD_TITLE = "멋진 티어표";

  private final TierItemRepository itemRepository;
  private final TierBoardRepository boardRepository;
  private final TierCommentRepository commentRepository;
  private final TierCommentReportRepository reportRepository;
  private final TierChatReportRepository chatReportRepository;

  public TierListWriter(
      TierItemRepository itemRepository,
      TierBoardRepository boardRepository,
      TierCommentRepository commentRepository,
      TierCommentReportRepository reportRepository,
      TierChatReportRepository chatReportRepository) {
    this.itemRepository = itemRepository;
    this.boardRepository = boardRepository;
    this.commentRepository = commentRepository;
    this.reportRepository = reportRepository;
    this.chatReportRepository = chatReportRepository;
  }

  /**
   * 고치기 결과.
   *
   * @param changes 바뀐 칸의 {@code {from, to}} — 비면 아무것도 쓰지 않았다
   */
  public record ItemUpdate(TierItem item, Map<String, Object> changes) {}

  /**
   * 포스터 바꾸기 결과.
   *
   * @param previousKey 바꾸기 전 키 — 같은 바이트면 새 키와 같고 쓰지 않았다
   */
  public record PosterChange(TierItem item, String previousKey) {

    public boolean changed() {
      return !item.getPosterAssetKey().equals(previousKey);
    }
  }

  /**
   * 티어표 제목 바꾸기 결과.
   *
   * @param board 바꾸기 전에 읽은 행 — 제목은 {@code title}이 맞다
   * @param previousTitle 바꾸기 전 제목 — 새 제목과 같으면 쓰지 않았다
   */
  public record BoardRename(TierBoard board, String title, String previousTitle) {

    public boolean changed() {
      return !title.equals(previousTitle);
    }
  }

  /**
   * 관리자 삭제·신고 처리 결과.
   *
   * @param deleted 이번에 지웠는가 — 이미 지운 댓글이면 거짓이고 카운트를 내리지 않았다
   * @param resolvedReports 처리 끝으로 옮긴 처리 대기 신고 수
   */
  public record CommentOutcome(TierComment comment, boolean deleted, int resolvedReports) {}

  /**
   * 채팅 신고 처리 결과.
   *
   * @param body 메시지 복사본 — 감사 기록 표지다
   * @param resolvedReports 처리 끝으로 옮긴 처리 대기 신고 수
   */
  public record ChatReportOutcome(String body, int resolvedReports) {}

  /** 작품 추가 — 맨 뒤 자리는 DELETED까지 센 최댓값 + 1이다. 잠그지 않는다: 동시 추가가 같은 자리를 받아도 {@code id}가 순서를 가른다. */
  public TierItem create(
      String title,
      Long animeId,
      String posterAssetKey,
      Integer firstAiredYear,
      Integer firstAiredQuarter,
      Integer popularity,
      Instant now) {
    int sortOrder = itemRepository.findMaxSortOrder() + 1;
    return itemRepository.save(
        TierItem.active(
            title,
            animeId,
            posterAssetKey,
            sortOrder,
            firstAiredYear,
            firstAiredQuarter,
            popularity,
            now));
  }

  /** 고치기 — 온 칸 가운데 지금 값과 다른 것만 바꾼다. */
  public ItemUpdate update(
      long itemId,
      String title,
      TierItem.Status status,
      Integer firstAiredYear,
      Integer firstAiredQuarter,
      Integer popularity,
      Instant now) {
    TierItem item = liveForUpdate(itemId);
    Map<String, Object> changes = new LinkedHashMap<>();
    if (title != null && !title.equals(item.getTitle())) {
      changes.put("title", fromTo(item.getTitle(), title));
      item.rename(title, now);
    }
    if (status != null && status != item.getStatus()) {
      changes.put("status", fromTo(item.getStatus().name(), status.name()));
      item.changeStatus(status, now);
    }
    if (firstAiredYear != null && !firstAiredYear.equals(item.getFirstAiredYear())) {
      changes.put("firstAiredYear", fromTo(item.getFirstAiredYear(), firstAiredYear));
      item.changeFirstAiredYear(firstAiredYear, now);
    }
    if (firstAiredQuarter != null && !firstAiredQuarter.equals(item.getFirstAiredQuarter())) {
      changes.put("firstAiredQuarter", fromTo(item.getFirstAiredQuarter(), firstAiredQuarter));
      item.changeFirstAiredQuarter(firstAiredQuarter, now);
    }
    if (popularity != null && !popularity.equals(item.getPopularity())) {
      changes.put("popularity", fromTo(item.getPopularity(), popularity));
      item.changePopularity(popularity, now);
    }
    return new ItemUpdate(item, changes);
  }

  /** 삭제 — DELETED 표시뿐이다. 그 작품의 배치 행은 cowatch-api 반영이 지운다. */
  public TierItem delete(long itemId, Instant now) {
    TierItem item = liveForUpdate(itemId);
    item.changeStatus(TierItem.Status.DELETED, now);
    return item;
  }

  /**
   * 순서 바꾸기 — 잠근 집합과 {@code itemIds}가 개수·원소까지 같을 때만 1부터 다시 매긴다.
   *
   * @return 자리가 바뀐 작품 수
   * @throws TierListException 집합이 다르거나 중복이 있으면 {@code order-mismatch}
   */
  public int reorder(List<Long> itemIds, Instant now) {
    Map<Long, TierItem> live =
        itemRepository.findAllForUpdate(LIVE).stream()
            .collect(Collectors.toMap(TierItem::getId, Function.identity()));
    if (itemIds.size() != live.size() || !live.keySet().equals(new HashSet<>(itemIds))) {
      throw TierListException.orderMismatch(live.size(), itemIds.size());
    }
    int moved = 0;
    for (int index = 0; index < itemIds.size(); index++) {
      if (live.get(itemIds.get(index)).moveTo(index + 1, now)) {
        moved++;
      }
    }
    return moved;
  }

  /** 포스터 키 바꾸기 — 업로드는 이미 끝나 있다. 키가 내용 해시라 같은 바이트면 같은 키이고 쓰지 않는다. */
  public PosterChange changePoster(long itemId, String posterAssetKey, Instant now) {
    TierItem item = liveForUpdate(itemId);
    String previous = item.getPosterAssetKey();
    if (!posterAssetKey.equals(previous)) {
      item.changePoster(posterAssetKey, now);
    }
    return new PosterChange(item, previous);
  }

  /** 티어표 제목 직접 입력 — 지금 제목과 같으면 쓰지 않는다. */
  public BoardRename renameBoard(String boardUid, String title) {
    return rename(boardForUpdate(boardUid), title);
  }

  /** 티어표 제목 간편 변경 — 번호는 티어표를 찾은 뒤에 받는다. 없는 티어표가 번호를 쓰지 않게. */
  public BoardRename renameBoardToDefault(String boardUid) {
    TierBoard board = boardForUpdate(boardUid);
    return rename(board, DEFAULT_BOARD_TITLE + boardRepository.nextDefaultTitleNumber());
  }

  /** 티어표 삭제 — {@code deleted_at}만 찍는다. 배치·좋아요·댓글·신고는 그대로다(LD-18). */
  public TierBoard deleteBoard(String boardUid, Instant now) {
    TierBoard board = boardForUpdate(boardUid);
    boardRepository.markDeleted(board.getId(), now);
    return board;
  }

  /**
   * 관리자 삭제 — 아직 지우지 않은 때만 지우고 티어표 댓글 수와 (답글이면) 부모 답글 수를 내린다. 처리 대기 신고는 «댓글 삭제»로 처리 끝이 된다.
   *
   * <p>지우기는 조건 갱신 한 문장이라 cowatch-api의 작성자 삭제와 겹쳐도 카운트가 한 번만 움직인다.
   */
  public CommentOutcome deleteComment(long commentId, Instant now) {
    TierComment comment = existingComment(commentId);
    boolean deleted = commentRepository.markDeleted(commentId, now) == 1;
    if (deleted) {
      commentRepository.decrementCommentCount(comment.getBoardId());
      if (comment.getParentId() != null) {
        commentRepository.decrementReplyCount(comment.getParentId());
      }
    }
    int resolved = reportRepository.resolvePending(commentId, Resolution.COMMENT_DELETED, now);
    return new CommentOutcome(comment, deleted, resolved);
  }

  /** 신고 «문제 없음» — 처리 대기 신고만 옮긴다. 댓글은 그대로다. */
  public CommentOutcome dismissReports(long commentId, Instant now) {
    TierComment comment = existingComment(commentId);
    int resolved = reportRepository.resolvePending(commentId, Resolution.DISMISSED, now);
    return new CommentOutcome(comment, false, resolved);
  }

  /** 채팅 신고 처리 — 그 메시지의 처리 대기 신고 전부에 결과를 적는다. 어드민 둘이 겹쳐도 먼저 커밋한 결과만 남는다. */
  public ChatReportOutcome resolveChatReports(
      UUID messageId, TierChatReport.Resolution resolution, Instant now) {
    TierChatReport report =
        chatReportRepository
            .findFirstByMessageIdOrderByIdDesc(messageId)
            .orElseThrow(() -> TierListException.chatReportNotFound(messageId));
    int resolved = chatReportRepository.resolvePending(messageId, resolution, now);
    return new ChatReportOutcome(report.getBody(), resolved);
  }

  private TierItem liveForUpdate(long itemId) {
    return itemRepository
        .findByIdForUpdate(itemId)
        .filter(item -> item.getStatus() != TierItem.Status.DELETED)
        .orElseThrow(() -> TierListException.itemNotFound(itemId));
  }

  private TierBoard boardForUpdate(String boardUid) {
    return boardRepository
        .findByBoardUidForUpdate(boardUid)
        .orElseThrow(() -> TierListException.boardNotFound(boardUid));
  }

  private BoardRename rename(TierBoard board, String title) {
    if (!title.equals(board.getTitle())) {
      boardRepository.rename(board.getId(), title);
    }
    return new BoardRename(board, title, board.getTitle());
  }

  private TierComment existingComment(long commentId) {
    return commentRepository
        .findById(commentId)
        .orElseThrow(() -> TierListException.commentNotFound(commentId));
  }

  private static Map<String, Object> fromTo(Object from, Object to) {
    Map<String, Object> change = new LinkedHashMap<>();
    change.put("from", from);
    change.put("to", to);
    return change;
  }
}
