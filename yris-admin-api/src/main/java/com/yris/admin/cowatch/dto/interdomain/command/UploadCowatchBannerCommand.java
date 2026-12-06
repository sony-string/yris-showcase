package com.yris.admin.cowatch.dto.interdomain.command;

/**
 * 배너용 포스터 올리기 — 커버 올리기와 같은 규칙이고 배너 칸만 바꾼다.
 *
 * @param bytes 파일 파트가 없으면 null
 */
public record UploadCowatchBannerCommand(long cowatchTitleId, byte[] bytes, String actorName) {}
