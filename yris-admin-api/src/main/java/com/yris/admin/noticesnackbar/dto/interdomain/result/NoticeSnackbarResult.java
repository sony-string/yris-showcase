package com.yris.admin.noticesnackbar.dto.interdomain.result;

import java.time.Instant;

/** 공지 스낵바 한 행의 지금 값. 문구·주소는 아직 없으면 빈 문자열이다. */
public record NoticeSnackbarResult(
    boolean enabled, String message, String url, Instant contentUpdatedAt, Instant updatedAt) {}
