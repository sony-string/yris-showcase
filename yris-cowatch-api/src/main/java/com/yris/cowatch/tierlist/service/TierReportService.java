package com.yris.cowatch.tierlist.service;

import com.yris.cowatch.common.exception.VisitorIdRequiredException;
import com.yris.cowatch.tierlist.dto.interdomain.command.ReportTierCommentCommand;
import com.yris.cowatch.tierlist.repository.TierCommentRepository;
import com.yris.cowatch.tierlist.repository.TierCommentRepository.CommentRow;
import com.yris.cowatch.tierlist.repository.TierRedisRepository.RateBucket;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 댓글 신고 — 형식이 맞으면 결과(접수·중복·자기 글·한도 초과·삭제된 댓글)와 관계없이 같은 응답이다(신고자가 결과를 보고 우회하지 못하게). 처리 구분은 INFO 로그
 * {@code tier.report}에만 남긴다. 본문·이름·방문자 번호는 싣지 않는다. 자기 글은 회원 토큰의 회원이 쓴 회원 댓글뿐이다 — 방문자 번호로는 가리지 않아,
 * 로그인하지 않은 신고는 같은 사람이 쓴 댓글이어도 접수한다.
 */
@Slf4j
@Service
public class TierReportService {

  static final String LOG_EVENT = "tier.report";
  static final int REASON_TEXT_MAX = 200;

  private final TierCommentRepository comments;
  private final TierRateLimiter rateLimiter;

  public TierReportService(TierCommentRepository comments, TierRateLimiter rateLimiter) {
    this.comments = comments;
    this.rateLimiter = rateLimiter;
  }

  /**
   * @throws VisitorIdRequiredException 회원 토큰도 방문자 번호도 없으면
   * @throws TierException {@code tier-comment-not-found}
   */
  public void report(ReportTierCommentCommand command) {
    String reasonText =
        "OTHER".equals(command.reason())
            ? TierInputs.requireText(command.reasonText(), REASON_TEXT_MAX, "reasonText")
            : null;
    boolean member = command.memberId() != null;
    if (!member && command.visitorId() == null) {
      throw new VisitorIdRequiredException();
    }
    String reporter = member ? "member:" + command.memberId() : "visitor:" + command.visitorId();
    CommentRow comment =
        comments
            .findById(command.commentId())
            .orElseThrow(() -> new TierException(TierErrorCode.COMMENT_NOT_FOUND));
    String outcome = outcome(command, comment, reporter, reasonText);
    log.atInfo()
        .addKeyValue("event", LOG_EVENT)
        .addKeyValue("outcome", outcome)
        .addKeyValue("commentId", comment.id())
        .addKeyValue("reporter", member ? "member" : "visitor")
        .log("tier comment report");
  }

  private String outcome(
      ReportTierCommentCommand command, CommentRow comment, String reporter, String reasonText) {
    if (comment.deletedAt() != null) {
      return "deleted";
    }
    if (command.memberId() != null && command.memberId().equals(comment.memberId())) {
      return "own";
    }
    if (comments.reportExists(comment.id(), reporter)) {
      return "duplicate";
    }
    RateBucket bucket =
        command.memberId() != null
            ? TierRateLimiter.bucket(
                rateLimiter.rates().report(), "report", "m", command.memberId())
            : TierRateLimiter.bucket(
                rateLimiter.rates().report(), "report", "v", command.visitorId());
    try {
      rateLimiter.consume(bucket);
    } catch (TierException e) {
      return "rate-limited";
    }
    int inserted = comments.insertReport(comment.id(), reporter, command.reason(), reasonText);
    return inserted == 1 ? "accepted" : "duplicate";
  }
}
