package com.yris.admin.tierlist.dto.interdomain.result;

import java.time.Instant;

/**
 * 티어표 하나 — 목록·제목 바꾸기가 같은 모양을 낸다.
 *
 * @param boardId 티어표 공개 식별자({@code t_…}) — 사용자 화면 주소에 쓰인다
 * @param commentCount 삭제되지 않은 댓글 + 답글 수
 */
public record TierBoardResult(String boardId, String title, int commentCount, Instant createdAt) {}
