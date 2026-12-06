package com.yris.admin.banner.dto.interdomain.result;

/** 이벤트 목록 카드 한 장 — 순서와 NEW 배지. */
public record EventListItemResult(long bannerId, int position, boolean isNew) {}
