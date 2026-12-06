package com.yris.core.event.dto.interdomain.command;

import com.yris.core.event.dto.interdomain.result.KurumiGameResult;
import java.util.UUID;

/**
 * 댓글 쓰기 입력 — 회원이면 {@code userId}, 비회원이면 {@code visitorId}·{@code guestName}이 찬다.
 *
 * @param userId 회원 내부 계정 번호. 비회원이면 null
 * @param visitorId 비회원 방문자 번호 — 30초 한도의 키. 회원이면 null
 * @param guestName 비회원이 입력한 이름(앞뒤 공백 제거 뒤 2~12자). 회원이면 null
 * @param content 본문(앞뒤 공백 제거 뒤 1~300자)
 * @param result 쓴 화면의 게임 결과. 결과 없이 쓰면(친구가 공유한 결과 화면) null
 */
public record PostKurumiCommentCommand(
    Long userId, UUID visitorId, String guestName, String content, KurumiGameResult result) {

  public static PostKurumiCommentCommand byMember(
      long userId, String content, KurumiGameResult result) {
    return new PostKurumiCommentCommand(userId, null, null, content, result);
  }

  public static PostKurumiCommentCommand byGuest(
      UUID visitorId, String guestName, String content, KurumiGameResult result) {
    return new PostKurumiCommentCommand(null, visitorId, guestName, content, result);
  }
}
