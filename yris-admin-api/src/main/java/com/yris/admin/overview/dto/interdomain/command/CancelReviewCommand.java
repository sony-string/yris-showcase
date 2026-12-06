package com.yris.admin.overview.dto.interdomain.command;

/**
 * 미소화 검수 명령의 회수.
 *
 * <p>식별자를 문자열로 받는 이유는 잡 취소와 같다 — 형식 판정을 프레임워크에 넘기면 카탈로그 슬러그가 응답에 나오지 않는다.
 *
 * <p><strong>사유가 필수다.</strong> 검수자가 내린 판정을 되돌리는 조작이라 «왜 되돌렸나»가 활동 기록에 남아야 한다 — 그 자리가 빈칸으로 남으면 나중에 그
 * 판정을 다시 읽을 수 없다.
 *
 * @param commandId 취소할 명령 — 검증 전 원문이다
 * @param reason 취소 사유 — 검증 전 원문이다
 * @param actorName 취소자 — 세션에서 온다
 */
public record CancelReviewCommand(String commandId, String reason, String actorName) {}
