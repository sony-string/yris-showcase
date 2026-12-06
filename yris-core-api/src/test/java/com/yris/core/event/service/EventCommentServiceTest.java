package com.yris.core.event.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yris.core.common.exception.ResourceNotFoundException;
import com.yris.core.event.dto.interdomain.command.DeleteEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.PostEventCommentCommand;
import com.yris.core.event.dto.interdomain.command.ReportEventCommentCommand;
import com.yris.core.event.dto.interdomain.query.EventCommentListQuery;
import com.yris.core.event.dto.interdomain.result.EventGameResult;
import com.yris.core.event.exception.EventCommentNotFoundException;
import com.yris.core.event.repository.EventCommentReportRepository;
import com.yris.core.event.repository.EventCommentRepository;
import com.yris.core.users.service.UserProfileService;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 이벤트 댓글 서비스의 이벤트 가르기 — 댓글을 받는 이벤트 목록과, 한 이벤트의 동작이 그 이벤트의 댓글만 찾는지.
 *
 * <p>목록·신고·가림의 실제 동작은 DB 를 거치는 통합 테스트가 본다. 여기서는 목록에 없는 키가 저장소·한도·회원 조회에 닿기 전에 끊기는지를 본다 — 끊기지 않으면 아무
 * 키로나 댓글이 쌓이고 한도도 쓰인다.
 */
@ExtendWith(MockitoExtension.class)
class EventCommentServiceTest {

  private static final String UNKNOWN = "no-such-event";
  private static final UUID VISITOR = UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e");

  @Mock private EventCommentRepository commentRepository;
  @Mock private EventCommentReportRepository reportRepository;
  @Mock private EventCommentCooldown cooldown;
  @Mock private UserProfileService userProfileService;

  private EventCommentService service;

  @BeforeEach
  void setUp() {
    service =
        new EventCommentService(commentRepository, reportRepository, cooldown, userProfileService);
  }

  @Test
  @DisplayName("댓글을 받는 이벤트는 지금 hero-rank 하나다")
  void opensHeroRankOnly() {
    assertThat(EventCommentService.EVENT_KEYS).containsExactly("hero-rank");
  }

  @Nested
  @DisplayName("댓글을 받지 않는 이벤트 키")
  class UnknownEvent {

    @Test
    @DisplayName("목록은 저장소를 읽지 않고 404 다")
    void listIsNotFound() {
      assertThatThrownBy(() -> service.list(new EventCommentListQuery(UNKNOWN, null, 20, null)))
          .isInstanceOf(ResourceNotFoundException.class);
      verifyNoInteractions(commentRepository, userProfileService);
    }

    @Test
    @DisplayName("쓰기는 회원 조회·30초 한도·저장에 닿지 않고 404 다")
    void postIsNotFound() {
      assertThatThrownBy(
              () ->
                  service.post(
                      PostEventCommentCommand.byGuest(
                          UNKNOWN, VISITOR, "지나가던", "C급", new EventGameResult("exam", "823"))))
          .isInstanceOf(ResourceNotFoundException.class);
      assertThatThrownBy(
              () -> service.post(PostEventCommentCommand.byMember(UNKNOWN, 7L, "S급", null)))
          .isInstanceOf(ResourceNotFoundException.class);
      verifyNoInteractions(commentRepository, cooldown, userProfileService);
    }

    @Test
    @DisplayName("지우기·신고는 댓글을 찾지 않고 404 다")
    void deleteAndReportAreNotFound() {
      assertThatThrownBy(() -> service.delete(new DeleteEventCommentCommand(UNKNOWN, 1L, 7L)))
          .isInstanceOf(ResourceNotFoundException.class);
      assertThatThrownBy(
              () -> service.report(ReportEventCommentCommand.byGuest(UNKNOWN, 1L, VISITOR)))
          .isInstanceOf(ResourceNotFoundException.class);
      verifyNoInteractions(commentRepository, reportRepository);
    }
  }

  @Nested
  @DisplayName("다른 이벤트의 댓글")
  class OtherEventComment {

    @Test
    @DisplayName("지우기는 주소의 이벤트 안에서만 찾고, 없으면 지우지 않고 event-comment-not-found 다")
    void deleteLooksUpWithinEvent() {
      given(commentRepository.findByIdAndEventKey(1L, "hero-rank")).willReturn(Optional.empty());

      assertThatThrownBy(() -> service.delete(new DeleteEventCommentCommand("hero-rank", 1L, 7L)))
          .isInstanceOf(EventCommentNotFoundException.class);
      then(commentRepository).should(never()).delete(any());
    }

    @Test
    @DisplayName("신고는 주소의 이벤트 안에서만 찾고, 없으면 신고를 넣지 않고 event-comment-not-found 다")
    void reportLooksUpWithinEvent() {
      given(commentRepository.findByIdAndEventKey(1L, "hero-rank")).willReturn(Optional.empty());

      assertThatThrownBy(
              () -> service.report(ReportEventCommentCommand.byMember("hero-rank", 1L, 7L)))
          .isInstanceOf(EventCommentNotFoundException.class);
      then(reportRepository).should(never()).insertForMember(anyLong(), anyLong());
      then(commentRepository).should(never()).incrementReportCount(anyLong(), anyInt());
    }
  }
}
