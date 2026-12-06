package com.yris.core.event.service;

import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.event.dto.interdomain.command.DeleteKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportKurumiCommentCommand;
import com.yris.core.event.dto.interdomain.query.KurumiCommentListQuery;
import com.yris.core.event.dto.interdomain.result.KurumiCommentPageResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentReportResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentResult;
import com.yris.core.event.dto.interdomain.result.KurumiCommentResult.AuthorType;
import com.yris.core.event.dto.interdomain.result.KurumiGameResult;
import com.yris.core.event.entity.KurumiComment;
import com.yris.core.event.exception.KurumiCommentForbiddenException;
import com.yris.core.event.exception.KurumiCommentNotFoundException;
import com.yris.core.event.repository.KurumiCommentReportRepository;
import com.yris.core.event.repository.KurumiCommentRepository;
import com.yris.core.users.dto.interdomain.query.DisplayNamesByUserIdsQuery;
import com.yris.core.users.dto.interdomain.result.MemberDisplayNameResult;
import com.yris.core.users.service.UserProfileService;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 쿠루미 이벤트 훈수 댓글 — 목록·쓰기·지우기·신고.
 *
 * <p>회원 댓글의 표시 이름은 저장하지 않고 읽을 때마다 users 도메인에서 지금 닉네임을 받는다. 그 조회가 탈퇴 표시가 있는 계정을 빼므로, 탈퇴 회원의 댓글은 목록에서
 * 빠진다(행은 계정이 물리 삭제될 때 FK 로 사라진다).
 *
 * <p>쓰기에는 클래스 수준 트랜잭션을 걸지 않는다. 30초 한도(Redis)를 DB 트랜잭션 밖에서 보기 위해서다 — 커넥션을 문 채 Redis 를 기다리면 빠듯한 RDS
 * 연결 수를 댓글 쓰기가 갉아먹는다. 저장은 저장소 한 번이라 그 자체가 트랜잭션이다.
 */
@Service
@RequiredArgsConstructor
public class KurumiCommentService {

  /** 이 수만큼 서로 다른 사람이 신고하면 가린다. */
  static final int HIDE_THRESHOLD = 0; // [비공개] 운영 값은 공개 저장소에서 제외

  /** 탈퇴 회원 댓글을 빼고 한 쪽을 채우려 더 읽는 횟수의 상한 — 넘으면 덜 찬 쪽과 커서를 그대로 준다. */
  private static final int MAX_SCAN_ROUNDS = 5;

  private final KurumiCommentRepository commentRepository;
  private final KurumiCommentReportRepository reportRepository;
  private final KurumiCommentCooldown cooldown;
  private final UserProfileService userProfileService;

  /**
   * 최신순 한 쪽 — 가린 댓글과 탈퇴 회원 댓글은 뺀다.
   *
   * <p>빼고 나서 덜 찼으면 이어서 더 읽어 채운다. 다음 커서는 <b>마지막으로 훑은</b> 댓글 번호다 — 빠진 댓글을 다음 쪽이 다시 읽지 않는다.
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public KurumiCommentPageResult list(KurumiCommentListQuery query) {
    List<KurumiCommentResult> items = new ArrayList<>();
    Long scanCursor = query.cursor();
    boolean hasMore = true;
    for (int round = 0;
        round < MAX_SCAN_ROUNDS && hasMore && items.size() < query.limit();
        round++) {
      int need = query.limit() - items.size();
      List<KurumiComment> rows =
          scanCursor == null
              ? commentRepository.findVisible(Limit.of(need + 1))
              : commentRepository.findVisibleBefore(scanCursor, Limit.of(need + 1));
      hasMore = rows.size() > need;
      List<KurumiComment> page = hasMore ? rows.subList(0, need) : rows;
      if (page.isEmpty()) {
        break;
      }
      Map<Long, MemberDisplayNameResult> names = displayNamesOf(page);
      for (KurumiComment comment : page) {
        if (!comment.isByMember() || names.containsKey(comment.getUserId())) {
          items.add(toResult(comment, names, query.viewerUserId()));
        }
      }
      scanCursor = page.getLast().getId();
    }
    return new KurumiCommentPageResult(items, hasMore ? scanCursor : null);
  }

  /**
   * 댓글을 쓴다 — 검증은 웹 경계가 끝냈다. 순서: (회원이면 지금 닉네임 확인) → 30초 한도 → 저장.
   *
   * <p>회원 닉네임을 먼저 읽는 것은 응답에 실을 이름이 필요해서이고, 인증 필터를 지난 뒤 탈퇴한 계정이면 401 로 끊는다. 한도는 저장 바로 앞에서 잡는다 — 검증을
   * 통과한 쓰기만 센다.
   *
   * @throws com.yris.core.event.exception.KurumiCommentRateLimitedException 같은 사람이 30초 안에 또 썼을 때
   */
  public KurumiCommentResult post(PostKurumiCommentCommand command) {
    KurumiGameResult result = command.result();
    String resultGame = result == null ? null : result.game().name();
    String resultCode = result == null ? null : result.code();
    if (command.userId() != null) {
      long userId = command.userId();
      MemberDisplayNameResult name =
          userProfileService
              .findDisplayNamesByUserIds(new DisplayNamesByUserIdsQuery(Set.of(userId)))
              .stream()
              .findFirst()
              .orElseThrow(() -> new UnauthenticatedException("인증이 필요합니다."));
      cooldown.acquireForMember(userId);
      KurumiComment saved =
          commentRepository.save(
              KurumiComment.byMember(userId, command.content(), resultGame, resultCode));
      return toResult(saved, Map.of(userId, name), userId);
    }
    cooldown.acquireForVisitor(command.visitorId());
    KurumiComment saved =
        commentRepository.save(
            KurumiComment.byGuest(command.guestName(), command.content(), resultGame, resultCode));
    return toResult(saved, Map.of(), null);
  }

  /**
   * 회원이 자기 댓글을 지운다 — 신고 행은 FK 로 함께 지워진다.
   *
   * @throws KurumiCommentNotFoundException 없거나 가린 댓글
   * @throws KurumiCommentForbiddenException 남의 댓글이나 비회원 댓글
   */
  @Transactional(transactionManager = "transactionManager")
  public void delete(DeleteKurumiCommentCommand command) {
    KurumiComment comment =
        commentRepository
            .findById(command.commentId())
            .filter(found -> !found.isHidden())
            .orElseThrow(KurumiCommentNotFoundException::new);
    if (!comment.isWrittenBy(command.userId())) {
      throw new KurumiCommentForbiddenException();
    }
    commentRepository.delete(comment);
  }

  /**
   * 신고한다 — 처음 신고한 사람일 때만 신고 수를 올리고, 서로 다른 신고자가 {@value #HIDE_THRESHOLD}명이 되면 가린다.
   *
   * <p>같은 사람이 다시 신고하면 아무것도 바꾸지 않고 지금 가림 여부를 준다. 이미 가린 댓글은 신고를 더 받지 않고 가림을 그대로 준다. 넣기와 올리기가 한
   * 트랜잭션이라, 신고 행만 남고 수가 안 오르는 일이 없다.
   *
   * @throws KurumiCommentNotFoundException 없는 댓글
   */
  @Transactional(transactionManager = "transactionManager")
  public KurumiCommentReportResult report(ReportKurumiCommentCommand command) {
    KurumiComment comment =
        commentRepository
            .findById(command.commentId())
            .orElseThrow(KurumiCommentNotFoundException::new);
    if (comment.isHidden()) {
      return new KurumiCommentReportResult(true);
    }
    int inserted =
        command.userId() != null
            ? reportRepository.insertForMember(comment.getId(), command.userId())
            : reportRepository.insertForVisitor(comment.getId(), command.visitorId());
    if (inserted == 0) {
      return new KurumiCommentReportResult(false);
    }
    commentRepository.incrementReportCount(comment.getId(), HIDE_THRESHOLD);
    return new KurumiCommentReportResult(commentRepository.findHiddenById(comment.getId()));
  }

  private Map<Long, MemberDisplayNameResult> displayNamesOf(List<KurumiComment> comments) {
    Set<Long> userIds =
        comments.stream()
            .filter(KurumiComment::isByMember)
            .map(KurumiComment::getUserId)
            .collect(Collectors.toSet());
    return userProfileService
        .findDisplayNamesByUserIds(new DisplayNamesByUserIdsQuery(userIds))
        .stream()
        .collect(Collectors.toMap(MemberDisplayNameResult::userId, Function.identity()));
  }

  private static KurumiCommentResult toResult(
      KurumiComment comment, Map<Long, MemberDisplayNameResult> names, Long viewerUserId) {
    if (comment.isByMember()) {
      MemberDisplayNameResult name = names.get(comment.getUserId());
      return new KurumiCommentResult(
          comment.getId(),
          AuthorType.MEMBER,
          name.nickname(),
          name.nicknameCode(),
          comment.getContent(),
          comment.getCreatedAt().truncatedTo(ChronoUnit.SECONDS),
          viewerUserId != null && comment.isWrittenBy(viewerUserId),
          gameResultOf(comment));
    }
    return new KurumiCommentResult(
        comment.getId(),
        AuthorType.GUEST,
        comment.getGuestName(),
        null,
        comment.getContent(),
        comment.getCreatedAt().truncatedTo(ChronoUnit.SECONDS),
        false,
        gameResultOf(comment));
  }

  /** 댓글에 남은 게임 결과 — 두 칸이 함께 차거나 함께 비는 것은 DB 제약이 지킨다. */
  private static KurumiGameResult gameResultOf(KurumiComment comment) {
    return comment.getResultGame() == null
        ? null
        : new KurumiGameResult(
            KurumiGameResult.Game.valueOf(comment.getResultGame()), comment.getResultCode());
  }
}
