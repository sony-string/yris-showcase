package com.yris.core.event.dto.interdomain.command;

import com.yris.core.event.dto.interdomain.result.EventGameResult;
import java.util.UUID;

/**
 * 이벤트 댓글 쓰기 입력 — 회원이면 {@code userId}, 비회원이면 {@code visitorId}·{@code guestName}이 찬다.
 *
 * @param eventKey 이벤트 키(예: {@code hero-rank}) — 댓글을 받는 키인지는 서비스가 본다
 * @param userId 회원 내부 계정 번호. 비회원이면 null
 * @param visitorId 비회원 방문자 번호 — 30초 한도의 키. 회원이면 null
 * @param guestName 비회원이 입력한 이름(앞뒤 공백 제거 뒤 2~12자). 회원이면 null
 * @param content 본문(앞뒤 공백 제거 뒤 1~300자)
 * @param result 쓴 화면의 게임 결과. 결과 없이 쓰면 null
 */
public record PostEventCommentCommand(
    String eventKey,
    Long userId,
    UUID visitorId,
    String guestName,
    String content,
    EventGameResult result) {

  public static PostEventCommentCommand byMember(
      String eventKey, long userId, String content, EventGameResult result) {
    return new PostEventCommentCommand(eventKey, userId, null, null, content, result);
  }

  public static PostEventCommentCommand byGuest(
      String eventKey, UUID visitorId, String guestName, String content, EventGameResult result) {
    return new PostEventCommentCommand(eventKey, null, visitorId, guestName, content, result);
  }
}
