package com.yris.core.noticesnackbar.dto.interdomain.result;

import java.time.Instant;

/**
 * 지금 보일 설문 공지 스낵바.
 *
 * @param id 설정 행 id(1)
 * @param message 공지 문구 — 비어 있지 않다
 * @param url 「참여하기」 이동 주소 — 비어 있지 않다
 * @param updatedAt 문구나 주소가 마지막으로 바뀐 시각({@code content_updated_at}) — 켜기/끄기로는 바뀌지 않는다
 */
public record NoticeSnackbarResult(int id, String message, String url, Instant updatedAt) {}
