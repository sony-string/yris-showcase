package com.yris.cowatch.block.dto.api.external.request;

/**
 * 차단 요청 본문 — 생략할 수 있다(옛 클라이언트는 본문 없이 부른다).
 *
 * @param roomId 차단한 방({@code r_} + 32자) — 비회원을 그 방에서 보이던 이름으로 목록에 풀 때 쓴다. 없거나 꼴이 틀리면 없는 것으로 본다
 */
public record BlockUserRequest(String roomId) {}
