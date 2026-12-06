package com.yris.admin.tierlist.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.crossdb.cowatch.entity.TierBoard;
import com.yris.admin.crossdb.cowatch.entity.TierChatReport;
import com.yris.admin.crossdb.cowatch.entity.TierChatReport.Resolution;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Status;
import com.yris.admin.crossdb.cowatch.repository.TierBoardRepository;
import com.yris.admin.crossdb.cowatch.repository.TierChatReportRepository;
import com.yris.admin.crossdb.cowatch.repository.TierChatReportRepository.GroupRow;
import com.yris.admin.tierlist.dto.interdomain.result.TierChatReportPageResult;
import java.time.Clock;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * 채팅 신고 흐름 — 메시지별 묶음과 처리.
 *
 * <p>채팅 원본은 저장되지 않아 처리는 신고 행에 결과를 적는 일뿐이다(댓글 신고의 «댓글 삭제»에 해당하는 동작이 없다). 보낸 사람·신고자 키는 엔티티에 매핑하지 않아
 * 응답과 감사 기록에 실릴 길이 없다.
 */
@Service
public class TierChatReportService {

  private static final String TARGET_TYPE = "tier_chat_report";

  /** 신고 처리 본문 {@code action}의 어휘. */
  enum ResolveAction {
    DISMISS(Resolution.DISMISSED, "tier_chat_report.dismiss"),
    CONFIRM(Resolution.CONFIRMED, "tier_chat_report.confirm");

    private final Resolution resolution;
    private final String auditAction;

    ResolveAction(Resolution resolution, String auditAction) {
      this.resolution = resolution;
      this.auditAction = auditAction;
    }
  }

  private final TierChatReportRepository reportRepository;
  private final TierBoardRepository boardRepository;
  private final TierListWriter writer;
  private final AuditRecorder auditRecorder;
  private final Clock clock;

  public TierChatReportService(
      TierChatReportRepository reportRepository,
      TierBoardRepository boardRepository,
      TierListWriter writer,
      AuditRecorder auditRecorder,
      Clock clock) {
    this.reportRepository = reportRepository;
    this.boardRepository = boardRepository;
    this.writer = writer;
    this.auditRecorder = auditRecorder;
    this.clock = clock;
  }

  /** 신고 묶음 — 고른 상태(기본 처리 대기)의 신고가 있는 메시지마다 하나, 마지막 신고가 늦은 메시지가 앞이다. */
  public TierChatReportPageResult reports(String rawStatus, String rawPage, String rawSize) {
    Status chosen =
        TierListRequestValidator.optionalStatusQuery(rawStatus, List.of(Status.values()));
    Status status = chosen == null ? Status.PENDING : chosen;
    int page = TierListRequestValidator.page(rawPage);
    int size = TierListRequestValidator.size(rawSize);

    Page<GroupRow> groups = reportRepository.findGroups(status, PageRequest.of(page - 1, size));
    long pendingTotal =
        status == Status.PENDING
            ? groups.getTotalElements()
            : reportRepository.countMessagesWithStatus(Status.PENDING);
    List<UUID> ids = groups.getContent().stream().map(GroupRow::getMessageId).toList();
    if (ids.isEmpty()) {
      return new TierChatReportPageResult(List.of(), groups.getTotalElements(), pendingTotal);
    }

    Map<UUID, List<TierChatReport>> reportsByMessage =
        reportRepository.findByStatusAmong(status, ids).stream()
            .collect(Collectors.groupingBy(TierChatReport::getMessageId));
    Set<Long> boardIds =
        reportsByMessage.values().stream()
            .flatMap(List::stream)
            .map(TierChatReport::getBoardId)
            .collect(Collectors.toSet());
    // 지운 티어표도 찾는다 — 신고는 티어표를 지워도 어드민에 남는다.
    Map<Long, TierBoard> boards =
        boardRepository.findAllById(boardIds).stream()
            .collect(Collectors.toMap(TierBoard::getId, Function.identity()));

    List<TierChatReportPageResult.Group> result =
        groups.getContent().stream()
            // 고른 뒤 다른 어드민이 처리해 그 상태 신고가 없어진 묶음은 뺀다 — 복사본이 신고 행뿐이다.
            .filter(group -> reportsByMessage.containsKey(group.getMessageId()))
            .map(
                group -> {
                  List<TierChatReport> reports = reportsByMessage.get(group.getMessageId());
                  TierChatReport latest = reports.getFirst();
                  TierBoard board = boards.get(latest.getBoardId());
                  return new TierChatReportPageResult.Group(
                      group.getMessageId(),
                      board.getBoardUid(),
                      board.getTitle(),
                      latest.getAuthorName(),
                      latest.getBody(),
                      latest.getSentAt(),
                      reports.size(),
                      TierCommentService.reasonCounts(reports, TierChatReport::getReason),
                      TierCommentService.otherReasons(
                          reports, TierChatReport::getReason, TierChatReport::getReasonText),
                      group.getLastReportedAt(),
                      lastResolution(reports));
                })
            .toList();
    return new TierChatReportPageResult(result, groups.getTotalElements(), pendingTotal);
  }

  /** 신고 처리 — 메시지 단위. 처리 대기 신고가 없으면(이미 처리됨) 아무것도 바꾸지 않고 200이다. */
  public void resolve(String rawMessageId, String rawAction, String actorName) {
    UUID messageId = TierListRequestValidator.uuidBody(rawMessageId, "messageId");
    ResolveAction action =
        TierListRequestValidator.enumBody(rawAction, ResolveAction.class, "action");
    TierListWriter.ChatReportOutcome outcome =
        writer.resolveChatReports(messageId, action.resolution, clock.instant());
    if (outcome.resolvedReports() == 0) {
      return;
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("messageId", messageId);
    detail.put("resolvedReports", outcome.resolvedReports());
    auditRecorder.record(
        new RecordAuditCommand(
            actorName,
            action.auditAction,
            TARGET_TYPE,
            null,
            TierCommentService.auditLabel(outcome.body()),
            detail));
  }

  /** 처리가 여러 차례였으면 마지막 결과다. 처리 대기 묶음이면 null. */
  private static String lastResolution(List<TierChatReport> reports) {
    return reports.stream()
        .filter(report -> report.getResolvedAt() != null)
        .max(Comparator.comparing(TierChatReport::getResolvedAt))
        .map(TierChatReport::getResolution)
        .map(Enum::name)
        .orElse(null);
  }
}
