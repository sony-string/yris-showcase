package com.yris.admin.cowatch.dto.interdomain.command;

/**
 * 커버 올리기.
 *
 * @param bytes 파일 파트가 없으면 null
 */
public record UploadCowatchCoverCommand(long cowatchTitleId, byte[] bytes, String actorName) {}
