package com.yris.admin.guiderequest.dto.interdomain.result;

import java.util.List;

/** 가이드 요청 목록 — 필터와 정렬이 이미 적용된 순서다. */
public record GuideRequestListResult(List<GuideRequestItemResult> items) {}
