package com.yris.core.event.dto.api.external.response;

import java.time.Instant;

/**
 * 댓글 한 건(CommentItem) — 목록 항목이자 쓰기 200 응답이다.
 *
 * @param id 댓글 번호
 * @param authorType {@code MEMBER} | {@code GUEST}
 * @param authorName 회원이면 지금 닉네임, 비회원이면 입력한 이름
 * @param authorCode 회원이면 6자리 닉네임 코드 문자열(예: {@code 000123}), 비회원이면 null
 * @param content 받은 글자 그대로의 본문 — 이스케이프는 화면 몫
 * @param createdAt 작성 시각(ISO-8601 UTC, 초 단위)
 * @param mine 보는 회원이 쓴 댓글인가 — 비회원에게는 늘 false
 * @param result 쓴 사람의 게임 결과 — 결과 없이 쓴 댓글이면 null
 */
public record KurumiCommentResponse(
    long id,
    String authorType,
    String authorName,
    String authorCode,
    String content,
    Instant createdAt,
    boolean mine,
    GameResultResponse result) {

  /**
   * 게임 결과.
   *
   * @param game {@code TRADE} | {@code QUIZ}
   * @param code 그 게임의 공유 주소 값 — 문구로 바꾸는 것은 화면 몫
   */
  public record GameResultResponse(String game, String code) {}
}
