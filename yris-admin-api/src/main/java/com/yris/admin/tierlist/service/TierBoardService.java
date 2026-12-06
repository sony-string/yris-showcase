package com.yris.admin.tierlist.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.crossdb.cowatch.entity.TierBoard;
import com.yris.admin.crossdb.cowatch.repository.TierBoardRepository;
import com.yris.admin.tierlist.dto.interdomain.command.RenameTierBoardCommand;
import com.yris.admin.tierlist.dto.interdomain.result.TierBoardPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierBoardResult;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * 티어표 흐름 — 목록과 제목 사후 수정(간편 변경 「멋진 티어표n」·직접 입력)·삭제.
 *
 * <p>제목을 바꿔도 보고 있는 티어표에 밀어 보내지 않고 잠그지도 않는다 — 사용자는 다시 열 때 바뀐 제목을 보고, 주인은 그 뒤에도 제목을 다시 고칠 수 있다. 삭제도
 * 밀어 보내지 않는다 — 다시 열 때 없는 티어표다.
 */
@Service
public class TierBoardService {

  private static final String TARGET_TYPE = "tier_board";

  private final TierBoardRepository boardRepository;
  private final TierListWriter writer;
  private final AuditRecorder auditRecorder;
  private final Clock clock;

  public TierBoardService(
      TierBoardRepository boardRepository,
      TierListWriter writer,
      AuditRecorder auditRecorder,
      Clock clock) {
    this.boardRepository = boardRepository;
    this.writer = writer;
    this.auditRecorder = auditRecorder;
    this.clock = clock;
  }

  /** 목록 — 최신순. 검색은 제목 부분 일치(대소문자 무시)이거나 공개 식별자 정확 일치다. */
  public TierBoardPageResult list(String rawQuery, String rawPage, String rawSize) {
    String search = TierListRequestValidator.optionalSearch(rawQuery, "q");
    int page = TierListRequestValidator.page(rawPage);
    int size = TierListRequestValidator.size(rawSize);

    String pattern = search == null ? null : TierListRequestValidator.containsPattern(search);
    Page<TierBoard> boards =
        boardRepository.findPage(pattern, search, PageRequest.of(page - 1, size));
    return new TierBoardPageResult(
        boards.getContent().stream().map(board -> result(board, board.getTitle())).toList(),
        boards.getTotalElements());
  }

  /** 직접 입력 — 주인 수정과 같은 규칙(앞뒤 공백을 뺀 1~40자). 지금 제목과 같으면 감사 기록이 없다. */
  public TierBoardResult rename(RenameTierBoardCommand command) {
    String title =
        TierListRequestValidator.title(
            command.title(), TierListRequestValidator.MAX_BOARD_TITLE_LENGTH);
    return recorded(writer.renameBoard(command.boardId(), title), command.actorName(), "input");
  }

  /** 간편 변경 — 「멋진 티어표」 뒤에 전체 공통 번호. 같은 제목 수를 세지 않으니 동시에 바꿔도 겹치지 않는다. */
  public TierBoardResult renameToDefault(String boardId, String actorName) {
    return recorded(writer.renameBoardToDefault(boardId), actorName, "default");
  }

  /** 삭제 — 지운 티어표는 어드민 목록과 사용자 화면에서 없는 티어표가 된다(LD-18). */
  public void delete(String boardId, String actorName) {
    TierBoard board = writer.deleteBoard(boardId, clock.instant());
    auditRecorder.record(
        new RecordAuditCommand(
            actorName,
            "tier_board.delete",
            TARGET_TYPE,
            board.getId(),
            board.getTitle(),
            Map.of()));
  }

  private TierBoardResult recorded(
      TierListWriter.BoardRename rename, String actorName, String via) {
    if (rename.changed()) {
      Map<String, Object> title = new LinkedHashMap<>();
      title.put("from", rename.previousTitle());
      title.put("to", rename.title());
      Map<String, Object> detail = new LinkedHashMap<>();
      detail.put("title", title);
      detail.put("via", via);
      auditRecorder.record(
          new RecordAuditCommand(
              actorName,
              "tier_board.rename",
              TARGET_TYPE,
              rename.board().getId(),
              rename.title(),
              detail));
    }
    return result(rename.board(), rename.title());
  }

  private static TierBoardResult result(TierBoard board, String title) {
    return new TierBoardResult(
        board.getBoardUid(), title, board.getCommentCount(), board.getCreatedAt());
  }
}
