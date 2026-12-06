package com.yris.admin.banner.dto.api.external.response;

/** 이벤트 목록 카드 한 장 — 배너 내용은 싣지 않는다(어드민 웹이 메인 배너 목록과 합친다). */
public record EventListItemResponse(long bannerId, int position, boolean isNew) {}
