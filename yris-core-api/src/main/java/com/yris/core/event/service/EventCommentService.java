package com.yris.core.event.service;

import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.event.dto.interdomain.command.DeleteEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportEventCommentCommand;
import com.yris.core.event.dto.interdomain.query.EventCommentListQuery;
import com.yris.core.event.dto.interdomain.result.EventCommentPageResult;
import com.yris.core.event.dto.interdomain.result.EventCommentReportResult;
import com.yris.core.event.dto.interdomain.result.EventCommentResult;
import com.yris.core.event.dto.interdomain.result.EventCommentResult.AuthorType;
import com.yris.core.event.dto.interdomain.result.EventGameResult;
import com.yris.core.event.entity.EventComment;
import com.yris.core.event.exception.EventCommentForbiddenException;
import com.yris.core.event.exception.EventCommentNotFoundException;
import com.yris.core.event.repository.EventCommentReportRepository;
import com.yris.core.event.repository.EventCommentRepository;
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
 * 이벤트 댓글 — 이벤트 키별 목록·쓰기·지우기·신고.
 *
 * <p>댓글을 받는 이벤트는 {@link #EVENT_KEYS}가 정한다. 목록에 없는 키는 어떤 동작이든 404 다 — 표는 키 형식만 보므로, 이 목록이 아무 키로나 댓글이
 * 쌓이는 것을 막는다. 한 이벤트의 동작은 그 이벤트의 댓글만 본다. 다른 이벤트의 댓글 번호로 지우거나 신고하면 없는 댓글이다.
 *
 * <p>회원 댓글의 표시 이름은 저장하지 않고 읽을 때마다 users 도메인에서 지금 닉네임을 받는다. 그 조회가 탈퇴 표시가 있는 계정을 빼므로, 탈퇴 회원의 댓글은 목록에서
 * 빠진다(행은 계정이 물리 삭제될 때 FK 로 사라진다).
 *
 * <p>쓰기에는 클래스 수준 트랜잭션을 걸지 않는다. 30초 한도(Redis)를 DB 트랜잭션 밖에서 보기 위해서다 — 커넥션을 문 채 Redis 를 기다리면 빠듯한 RDS
 * 연결 수를 댓글 쓰기가 갉아먹는다. 저장은 저장소 한 번이라 그 자체가 트랜잭션이다.
 */
@Service
@RequiredArgsConstructor
public class EventCommentService {

  /** 댓글을 받는 이벤트 키 — 이벤트 페이지 주소의 마지막 칸이다(yris.live/event/hero-rank). 이벤트를 열 때 여기에 더한다. */
  static final Set<String> EVENT_KEYS = Set.of("hero-rank");

  /** 이 수만큼 서로 다른 사람이 신고하면 가린다. */
  static final int HIDE_THRESHOLD = 0; // [비공개] 운영 값은 공개 저장소에서 제외

  /** 탈퇴 회원 댓글을 빼고 한 쪽을 채우려 더 읽는 횟수의 상한 — 넘으면 덜 찬 쪽과 커서를 그대로 준다. */
  private static final int MAX_SCAN_ROUNDS = 5;

  private final EventCommentRepository commentRepository;
  private final EventCommentReportRepository reportRepository;
  private final EventCommentCooldown cooldown;
  private final UserProfileService userProfileService;

  /**
   * 한 이벤트의 최신순 한 쪽 — 가린 댓글과 탈퇴 회원 댓글은 뺀다.
   *
   * <p>빼고 나서 덜 찼으면 이어서 더 읽어 채운다. 다음 커서는 <b>마지막으로 훑은</b> 댓글 번호다 — 빠진 댓글을 다음 쪽이 다시 읽지 않는다.
   *
   * @throws ResourceNotFoundException 댓글을 받는 이벤트가 아닐 때
   */
  @Transactional(transactionManager = "transactionManager", readOnly = true)
  public EventCommentPageResult list(EventCommentListQuery query) {
    requireOpenEvent(query.eventKey());
    List<EventCommentResult> items = new ArrayList<>();
    Long scanCursor = query.cursor();
    boolean hasMore = true;
    for (int round = 0;
        round < MAX_SCAN_ROUNDS && hasMore && items.size() < query.limit();
        round++) {
      int need = query.limit() - items.size();
      List<EventComment> rows =
          scanCursor == null
              ? commentRepository.findVisible(query.eventKey(), Limit.of(need + 1))
              : commentRepository.findVisibleBefore(
                  query.eventKey(), scanCursor, Limit.of(need + 1));
      hasMore = rows.size() > need;
      List<EventComment> page = hasMore ? rows.subList(0, need) : rows;
      if (page.isEmpty()) {
        break;
      }
      Map<Long, MemberDisplayNameResult> names = displayNamesOf(page);
      for (EventComment comment : page) {
        if (!comment.isByMember() || names.containsKey(comment.getUserId())) {
          items.add(toResult(comment, names, query.viewerUserId()));
        }
      }
      scanCursor = page.getLast().getId();
    }
    return new EventCommentPageResult(items, hasMore ? scanCursor : null);
  }

  /**
   * 댓글을 쓴다 — 형식 검증은 웹 경계가 끝냈다. 순서: 이벤트 확인 → (회원이면 지금 닉네임 확인) → 30초 한도 → 저장.
   *
   * <p>회원 닉네임을 먼저 읽는 것은 응답에 실을 이름이 필요해서이고, 인증 필터를 지난 뒤 탈퇴한 계정이면 401 로 끊는다. 한도는 저장 바로 앞에서 잡는다 — 검증을
   * 통과한 쓰기만 센다.
   *
   * @throws ResourceNotFoundException 댓글을 받는 이벤트가 아닐 때
   * @throws com.yris.core.event.exception.EventCommentRateLimitedException 같은 사람이 같은 이벤트에 30초 안에 또
   *     썼을 때
   */
  public EventCommentResult post(PostEventCommentCommand command) {
    String eventKey = command.eventKey();
    requireOpenEvent(eventKey);
    EventGameResult result = command.result();
    String resultGame = result == null ? null : result.game();
    String resultCode = result == null ? null : result.code();
    if (command.userId() != null) {
      long userId = command.userId();
      MemberDisplayNameResult name =
          userProfileService
              .findDisplayNamesByUserIds(new DisplayNamesByUserIdsQuery(Set.of(userId)))
              .stream()
              .findFirst()
              .orElseThrow(() -> new UnauthenticatedException("인증이 필요합니다."));
      cooldown.acquireForMember(eventKey, userId);
      EventComment saved =
          commentRepository.save(
              EventComment.byMember(eventKey, userId, command.content(), resultGame, resultCode));
      return toResult(saved, Map.of(userId, name), userId);
    }
    cooldown.acquireForVisitor(eventKey, command.visitorId());
    EventComment saved =
        commentRepository.save(
            EventComment.byGuest(
                eventKey, command.guestName(), command.content(), resultGame, resultCode));
    return toResult(saved, Map.of(), null);
  }

  /**
   * 회원이 자기 댓글을 지운다 — 신고 행은 FK 로 함께 지워진다.
   *
   * @throws ResourceNotFoundException 댓글을 받는 이벤트가 아닐 때
   * @throws EventCommentNotFoundException 없거나 가린 댓글, 다른 이벤트의 댓글
   * @throws EventCommentForbiddenException 남의 댓글이나 비회원 댓글
   */
  @Transactional(transactionManager = "transactionManager")
  public void delete(DeleteEventCommentCommand command) {
    requireOpenEvent(command.eventKey());
    EventComment comment =
        commentRepository
            .findByIdAndEventKey(command.commentId(), command.eventKey())
            .filter(found -> !found.isHidden())
            .orElseThrow(EventCommentNotFoundException::new);
    if (!comment.isWrittenBy(command.userId())) {
      throw new EventCommentForbiddenException();
    }
    commentRepository.delete(comment);
  }

  /**
   * 신고한다 — 처음 신고한 사람일 때만 신고 수를 올리고, 서로 다른 신고자가 {@value #HIDE_THRESHOLD}명이 되면 가린다.
   *
   * <p>같은 사람이 다시 신고하면 아무것도 바꾸지 않고 지금 가림 여부를 준다. 이미 가린 댓글은 신고를 더 받지 않고 가림을 그대로 준다. 넣기와 올리기가 한
   * 트랜잭션이라, 신고 행만 남고 수가 안 오르는 일이 없다.
   *
   * @throws ResourceNotFoundException 댓글을 받는 이벤트가 아닐 때
   * @throws EventCommentNotFoundException 없는 댓글, 다른 이벤트의 댓글
   */
  @Transactional(transactionManager = "transactionManager")
  public EventCommentReportResult report(ReportEventCommentCommand command) {
    requireOpenEvent(command.eventKey());
    EventComment comment =
        commentRepository
            .findByIdAndEventKey(command.commentId(), command.eventKey())
            .orElseThrow(EventCommentNotFoundException::new);
    if (comment.isHidden()) {
      return new EventCommentReportResult(true);
    }
    int inserted =
        command.userId() != null
            ? reportRepository.insertForMember(comment.getId(), command.userId())
            : reportRepository.insertForVisitor(comment.getId(), command.visitorId());
    if (inserted == 0) {
      return new EventCommentReportResult(false);
    }
    commentRepository.incrementReportCount(comment.getId(), HIDE_THRESHOLD);
    return new EventCommentReportResult(commentRepository.findHiddenById(comment.getId()));
  }

  /** 댓글을 받는 이벤트인가 — 아니면 없는 주소와 같은 404 다. */
  private static void requireOpenEvent(String eventKey) {
    if (!EVENT_KEYS.contains(eventKey)) {
      throw new ResourceNotFoundException("댓글을 받는 이벤트가 아니다: eventKey=" + eventKey);
    }
  }

  private Map<Long, MemberDisplayNameResult> displayNamesOf(List<EventComment> comments) {
    Set<Long> userIds =
        comments.stream()
            .filter(EventComment::isByMember)
            .map(EventComment::getUserId)
            .collect(Collectors.toSet());
    return userProfileService
        .findDisplayNamesByUserIds(new DisplayNamesByUserIdsQuery(userIds))
        .stream()
        .collect(Collectors.toMap(MemberDisplayNameResult::userId, Function.identity()));
  }

  private static EventCommentResult toResult(
      EventComment comment, Map<Long, MemberDisplayNameResult> names, Long viewerUserId) {
    if (comment.isByMember()) {
      MemberDisplayNameResult name = names.get(comment.getUserId());
      return new EventCommentResult(
          comment.getId(),
          AuthorType.MEMBER,
          name.nickname(),
          name.nicknameCode(),
          comment.getContent(),
          comment.getCreatedAt().truncatedTo(ChronoUnit.SECONDS),
          viewerUserId != null && comment.isWrittenBy(viewerUserId),
          gameResultOf(comment));
    }
    return new EventCommentResult(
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
  private static EventGameResult gameResultOf(EventComment comment) {
    return comment.getResultGame() == null
        ? null
        : new EventGameResult(comment.getResultGame(), comment.getResultCode());
  }
}
