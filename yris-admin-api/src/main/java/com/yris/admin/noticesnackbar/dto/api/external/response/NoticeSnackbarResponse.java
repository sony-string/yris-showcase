package com.yris.admin.noticesnackbar.dto.api.external.response;

import java.time.Instant;

/**
 * 공지 스낵바 {@code {enabled, message, url, contentUpdatedAt, updatedAt}} — 조회·두 저장이 같은 모양이다.
 *
 * <p>{@code contentUpdatedAt}은 문구나 주소가 실제로 바뀐 시각(사용자 화면의 닫힘 기억 키), {@code updatedAt}은 마지막 저장 시각이다.
 * 문구·주소는 아직 없으면 빈 문자열이다.
 */
public record NoticeSnackbarResponse(
    boolean enabled, String message, String url, Instant contentUpdatedAt, Instant updatedAt) {}
