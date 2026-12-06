package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.tierlist.dto.interdomain.command.ToggleTierLikeCommand;
import com.yris.cowatch.tierlist.dto.interdomain.result.TierLikeResult;
import com.yris.cowatch.tierlist.repository.TierBoardRepository;
import com.yris.cowatch.tierlist.repository.TierBoardRepository.BoardRow;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** 좋아요 켜기·끄기 — 방문자 번호당 하나. 행이 실제로 바뀌었을 때만 수를 고친다(같은 요청을 두 번 보내도 수가 한 번만 바뀐다). 켜기·끄기가 같은 버킷을 쓴다. */
@Service
public class TierLikeService {

  private final TierBoardRepository boards;
  private final TierRateLimiter rateLimiter;
  private final TransactionTemplate transaction;

  public TierLikeService(
      TierBoardRepository boards, TierRateLimiter rateLimiter, TransactionTemplate transaction) {
    this.boards = boards;
    this.rateLimiter = rateLimiter;
    this.transaction = transaction;
  }

  /**
   * @throws TierException {@code tier-board-not-found} · {@code rate-limited}
   */
  public TierLikeResult toggle(ToggleTierLikeCommand command) {
    String boardId = TierInputs.requireBoardId(command.boardId());
    BoardRow board =
        boards
            .findByUid(boardId)
            .orElseThrow(() -> new TierException(TierErrorCode.BOARD_NOT_FOUND));
    rateLimiter.consume(
        TierRateLimiter.bucket(
            rateLimiter.rates().likeVisitor(), "like", "v", command.visitorId()));
    Integer likeCount =
        transaction.execute(
            status -> {
              int changed =
                  command.liked()
                      ? boards.insertLike(board.id(), command.visitorId())
                      : boards.deleteLike(board.id(), command.visitorId());
              if (changed == 1) {
                return boards.addLikeCount(board.id(), command.liked() ? 1 : -1);
              }
              return boards.findById(board.id()).map(BoardRow::likeCount).orElse(0);
            });
    return new TierLikeResult(command.liked(), likeCount == null ? 0 : likeCount);
  }
}
