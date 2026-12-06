package com.yris.core.noticesnackbar.dto.api.external.response;

import java.time.Instant;

/**
 * {@code GET /v1/notice-snackbar} 200 응답.
 *
 * <p>화면은 {@code ${id}:${updatedAt}}을 닫힘 기억 키로 쓴다 — 문구나 주소를 고쳐 저장하면 {@code updatedAt}이 바뀌어 닫았던 공지가
 * 다시 뜬다.
 *
 * @param id 설정 행 id(1)
 * @param message 공지 문구(한국어 한 칸 — 영어 화면도 같은 문구)
 * @param url 「참여하기」 이동 주소
 * @param updatedAt 문구나 주소가 마지막으로 바뀐 시각(ISO-8601 UTC) — 켜기/끄기로는 바뀌지 않는다
 */
public record NoticeSnackbarResponse(int id, String message, String url, Instant updatedAt) {}
