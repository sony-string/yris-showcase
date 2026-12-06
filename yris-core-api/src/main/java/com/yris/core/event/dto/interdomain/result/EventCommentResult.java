package com.yris.core.event.dto.interdomain.result;

import java.time.Instant;

/**
 * 이벤트 댓글 한 건.
 *
 * @param id 댓글 번호
 * @param authorType 회원 댓글인가 비회원 댓글인가
 * @param authorName 회원이면 지금 닉네임, 비회원이면 입력한 이름
 * @param authorCode 회원이면 6자리로 0 채운 닉네임 코드, 비회원이면 null
 * @param content 받은 글자 그대로의 본문
 * @param createdAt 작성 시각(초 단위)
 * @param mine 보는 회원이 쓴 댓글인가 — 비회원에게는 늘 false
 * @param result 쓴 사람의 게임 결과. 결과 없이 쓴 댓글이면 null
 */
public record EventCommentResult(
    long id,
    AuthorType authorType,
    String authorName,
    String authorCode,
    String content,
    Instant createdAt,
    boolean mine,
    EventGameResult result) {

  /** 글쓴이 종류. */
  public enum AuthorType {
    MEMBER,
    GUEST
  }
}
