package com.yris.admin.member.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 회원 목록 한 페이지 — 범위 밖 페이지는 빈 목록과 실제 전체 건수다.
 *
 * @param page 1부터 세는 현재 페이지
 * @param size 한 페이지 크기
 * @param totalCount 조건에 맞는 전체 건수
 */
public record MemberPageResult(List<Item> items, int page, int size, long totalCount) {

  public MemberPageResult {
    items = List.copyOf(items);
  }

  /**
   * 목록 한 줄 — 보이는 칸 넷(SD-2).
   *
   * @param uid 회원 식별번호의 소문자 정식 표기
   * @param nicknameCode 0 채움 6자리
   * @param joinedAt 가입 시각({@code users.created_at})
   */
  public record Item(String uid, String nickname, String nicknameCode, Instant joinedAt) {}
}
