package com.yris.admin.cowatch.dto.interdomain.command;

/** 넷플릭스 작품 떼기(SD-26). */
public record DetachNetflixTitleCommand(
    long cowatchTitleId, long netflixTitleId, String actorName) {}
