package com.yris.admin.banner.dto.interdomain.command;

/** 배너 사진 올리기 — 파일 파트가 없으면 {@code bytes}가 null이다. */
public record UploadMainBannerImageCommand(byte[] bytes) {}
