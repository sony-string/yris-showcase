package com.yris.admin.tierlist.service;

import com.yris.admin.audit.dto.interdomain.command.RecordAuditCommand;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.crossdb.core.repository.MemberRepository;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberProfileRow;
import com.yris.admin.crossdb.core.repository.MemberRepository.MemberRow;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Reason;
import com.yris.admin.crossdb.cowatch.repository.TierCommentReportRepository;
import com.yris.admin.crossdb.cowatch.repository.TierCommentReportRepository.CommentCount;
import com.yris.admin.crossdb.cowatch.repository.TierCommentReportRepository.GroupRow;
import com.yris.admin.crossdb.cowatch.repository.TierCommentRepository;
import com.yris.admin.crossdb.cowatch.repository.TierCommentRepository.CommentRow;
import com.yris.admin.tierlist.dto.interdomain.result.TierCommentPageResult;
import com.yris.admin.tierlist.dto.interdomain.result.TierReportPageResult;
import java.time.Clock;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 댓글·신고 흐름 — 댓글 목록·관리자 삭제, 신고 묶음·처리.
 *
 * <p>회원 작성자 이름은 {@code yris_core} 현재 닉네임으로 응답 직전에 한 번에 푼다. 댓글에 이름을 남기지 않으므로 회원이 닉네임을 바꾸면 화면도 바뀐 이름을
 * 보인다. 탈퇴했거나 프로필이 없으면 이름은 null이다.
 *
 * <p>관리자 삭제는 보고 있는 티어표에 밀어 보내지 않는다 — 사용자는 다시 불러올 때 「삭제된 댓글입니다」를 본다.
 */
@Service
public class TierCommentService {

  /** 닉네임 검색이 보는 회원 상한 — 넘으면 가입 최신순 앞의 이만큼만 본다. 본문·비회원 이름 일치는 영향이 없다. */
  static final int MAX_NICKNAME_MATCHES = 500;

  /** 묶음에 싣는 기타 사유 글 상한. */
  static final int MAX_OTHER_REASONS = 5;

  /** 감사 기록 대상 이름 — 댓글 본문 앞부분. */
  private static final int LABEL_LENGTH = 50;

  private static final String TARGET_TYPE = "tier_comment";

  /** 쿼리 {@code status}의 어휘 — 표에는 없고 {@code deleted_at}으로 판정한다. */
  enum CommentStatus {
    VISIBLE,
    DELETED
  }

  /** 신고 처리 본문 {@code action}의 어휘. */
  enum ResolveAction {
    DISMISS,
    DELETE_COMMENT
  }

  private final TierCommentRepository commentRepository;
  private final TierCommentReportRepository reportRepository;
  private final MemberRepository memberRepository;
  private final TierListWriter writer;
  private final AuditRecorder auditRecorder;
  private final Clock clock;

  public TierCommentService(
      TierCommentRepository commentRepository,
      TierCommentReportRepository reportRepository,
      MemberRepository memberRepository,
      TierListWriter writer,
      AuditRecorder auditRecorder,
      Clock clock) {
    this.commentRepository = commentRepository;
    this.reportRepository = reportRepository;
    this.memberRepository = memberRepository;
    this.writer = writer;
    this.auditRecorder = auditRecorder;
    this.clock = clock;
  }

  /** 댓글 목록 — 댓글·답글 함께 최신순. 검색은 본문·비회원 이름·회원 현재 닉네임이다. */
  public TierCommentPageResult list(
      String rawQuery, String rawStatus, String rawPage, String rawSize) {
    String search = TierListRequestValidator.optionalSearch(rawQuery, "q");
    CommentStatus status =
        TierListRequestValidator.optionalStatusQuery(rawStatus, List.of(CommentStatus.values()));
    int page = TierListRequestValidator.page(rawPage);
    int size = TierListRequestValidator.size(rawSize);

    String pattern = search == null ? null : TierListRequestValidator.containsPattern(search);
    List<UUID> memberIds = pattern == null ? List.of() : membersMatching(pattern);
    Page<CommentRow> rows =
        commentRepository.findPage(
            status == CommentStatus.VISIBLE,
            status == CommentStatus.DELETED,
            pattern,
            memberIds,
            PageRequest.of(page - 1, size));

    List<Long> ids = rows.getContent().stream().map(CommentRow::getId).toList();
    Map<Long, Long> reportCounts =
        ids.isEmpty()
            ? Map.of()
            : reportRepository.countAmong(ids).stream()
                .collect(Collectors.toMap(CommentCount::getCommentId, CommentCount::getCount));
    Map<UUID, String> names = memberNames(rows.getContent());
    return new TierCommentPageResult(
        rows.getContent().stream()
            .map(
                row ->
                    new TierCommentPageResult.Comment(
                        row.getId(),
                        row.getBoardUid(),
                        row.getBoardTitle(),
                        row.getParentId(),
                        authorName(row, names),
                        row.getMemberId() != null,
                        row.getBody(),
                        row.getDeletedAt() != null,
                        reportCounts.getOrDefault(row.getId(), 0L),
                        row.getCreatedAt()))
            .toList(),
        rows.getTotalElements());
  }

  /** 관리자 삭제 — 이미 지운 댓글이면 카운트를 그대로 두고 200이다. */
  public void delete(long commentId, String actorName) {
    TierListWriter.CommentOutcome outcome = writer.deleteComment(commentId, clock.instant());
    recordDeletion(outcome, actorName, "comments");
  }

  /** 신고 묶음 — 고른 상태(기본 처리 대기)의 신고가 있는 댓글마다 하나, 마지막 신고가 늦은 댓글이 앞이다. */
  public TierReportPageResult reports(String rawStatus, String rawPage, String rawSize) {
    TierCommentReport.Status chosen =
        TierListRequestValidator.optionalStatusQuery(
            rawStatus, List.of(TierCommentReport.Status.values()));
    TierCommentReport.Status status = chosen == null ? TierCommentReport.Status.PENDING : chosen;
    int page = TierListRequestValidator.page(rawPage);
    int size = TierListRequestValidator.size(rawSize);

    Page<GroupRow> groups = reportRepository.findGroups(status, PageRequest.of(page - 1, size));
    long pendingTotal =
        status == TierCommentReport.Status.PENDING
            ? groups.getTotalElements()
            : reportRepository.countCommentsWithStatus(TierCommentReport.Status.PENDING);
    List<Long> ids = groups.getContent().stream().map(GroupRow::getCommentId).toList();
    if (ids.isEmpty()) {
      return new TierReportPageResult(List.of(), groups.getTotalElements(), pendingTotal);
    }

    Map<Long, CommentRow> comments =
        commentRepository.findRows(ids).stream()
            .collect(Collectors.toMap(CommentRow::getId, Function.identity()));
    Map<Long, List<TierCommentReport>> reportsByComment =
        reportRepository.findByStatusAmong(status, ids).stream()
            .collect(Collectors.groupingBy(TierCommentReport::getCommentId));
    Map<UUID, String> names = memberNames(comments.values());
    List<TierReportPageResult.Group> result =
        groups.getContent().stream()
            .filter(group -> comments.containsKey(group.getCommentId()))
            .map(
                group -> {
                  CommentRow comment = comments.get(group.getCommentId());
                  List<TierCommentReport> reports =
                      reportsByComment.getOrDefault(group.getCommentId(), List.of());
                  return new TierReportPageResult.Group(
                      comment.getId(),
                      comment.getBoardUid(),
                      comment.getBoardTitle(),
                      authorName(comment, names),
                      comment.getMemberId() != null,
                      comment.getBody(),
                      comment.getDeletedAt() != null,
                      reports.size(),
                      reasonCounts(reports, TierCommentReport::getReason),
                      otherReasons(
                          reports, TierCommentReport::getReason, TierCommentReport::getReasonText),
                      group.getLastReportedAt());
                })
            .toList();
    return new TierReportPageResult(result, groups.getTotalElements(), pendingTotal);
  }

  /** 신고 처리 — 댓글 단위. «문제 없음»은 처리 대기 신고만 옮기고, «댓글 삭제»는 관리자 삭제와 같다. */
  public void resolve(JsonNode rawCommentId, String rawAction, String actorName) {
    long commentId = TierListRequestValidator.positiveLong(rawCommentId, "commentId");
    ResolveAction action =
        TierListRequestValidator.enumBody(rawAction, ResolveAction.class, "action");
    if (action == ResolveAction.DELETE_COMMENT) {
      recordDeletion(writer.deleteComment(commentId, clock.instant()), actorName, "reports");
      return;
    }
    TierListWriter.CommentOutcome outcome = writer.dismissReports(commentId, clock.instant());
    if (outcome.resolvedReports() > 0) {
      record(
          actorName,
          "tier_comment.reports_dismiss",
          outcome,
          Map.of("resolvedReports", outcome.resolvedReports()));
    }
  }

  /** 닉네임이 패턴에 맞는 활성 회원 — 가입 최신순 상한까지. */
  private List<UUID> membersMatching(String pattern) {
    return memberRepository
        .findRows(pattern, null, null, PageRequest.of(0, MAX_NICKNAME_MATCHES))
        .map(MemberRow::getUid)
        .getContent();
  }

  /** 회원 작성자의 현재 닉네임 — 한 번에 묻는다. 탈퇴·프로필 없음은 빠진다. 빈 집합은 묻지 않는다. */
  private Map<UUID, String> memberNames(Collection<CommentRow> rows) {
    Set<UUID> memberIds =
        rows.stream()
            .map(CommentRow::getMemberId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
    if (memberIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, String> names = new HashMap<>();
    for (MemberProfileRow profile : memberRepository.findProfiles(memberIds)) {
      if (profile.getDeletedAt() == null && profile.getNickname() != null) {
        names.put(profile.getUid(), profile.getNickname());
      }
    }
    return names;
  }

  private static String authorName(CommentRow row, Map<UUID, String> names) {
    return row.getMemberId() == null ? row.getGuestName() : names.get(row.getMemberId());
  }

  /** 사유 → 건수, 1건 이상인 사유만 사유 정의 순으로. 댓글·채팅 신고가 같이 쓴다. */
  static <R> Map<String, Long> reasonCounts(List<R> reports, Function<R, Reason> reasonOf) {
    Map<Reason, Long> counted =
        reports.stream().collect(Collectors.groupingBy(reasonOf, Collectors.counting()));
    Map<String, Long> ordered = new LinkedHashMap<>();
    for (Reason reason : Reason.values()) {
      if (counted.containsKey(reason)) {
        ordered.put(reason.name(), counted.get(reason));
      }
    }
    return ordered;
  }

  /** 비지 않은 기타 사유 글 — 받은 목록이 최신순이라 앞에서 자른다. 댓글·채팅 신고가 같이 쓴다. */
  static <R> List<String> otherReasons(
      List<R> reports, Function<R, Reason> reasonOf, Function<R, String> reasonTextOf) {
    return reports.stream()
        .filter(report -> reasonOf.apply(report) == Reason.OTHER)
        .map(reasonTextOf)
        .filter(text -> text != null && !text.isBlank())
        .limit(MAX_OTHER_REASONS)
        .toList();
  }

  private void recordDeletion(TierListWriter.CommentOutcome outcome, String actorName, String via) {
    if (!outcome.deleted() && outcome.resolvedReports() == 0) {
      return;
    }
    Map<String, Object> detail = new LinkedHashMap<>();
    detail.put("via", via);
    detail.put("deleted", outcome.deleted());
    detail.put("resolvedReports", outcome.resolvedReports());
    record(actorName, "tier_comment.delete", outcome, detail);
  }

  private void record(
      String actorName,
      String action,
      TierListWriter.CommentOutcome outcome,
      Map<String, Object> detail) {
    auditRecorder.record(
        new RecordAuditCommand(
            actorName,
            action,
            TARGET_TYPE,
            outcome.comment().getId(),
            auditLabel(outcome.comment().getBody()),
            detail));
  }

  /** 감사 기록 대상 이름 — 본문 앞부분. 댓글·채팅 신고가 같이 쓴다. */
  static String auditLabel(String body) {
    int end =
        body.offsetByCodePoints(0, Math.min(LABEL_LENGTH, body.codePointCount(0, body.length())));
    return body.substring(0, end);
  }
}
