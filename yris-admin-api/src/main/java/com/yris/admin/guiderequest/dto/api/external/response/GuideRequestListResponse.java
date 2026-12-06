package com.yris.admin.guiderequest.dto.api.external.response;

import java.util.List;

/** 가이드 요청 목록 — 페이지가 없다. 요청이 들어온 작품 수가 한 화면에 담길 만큼이라 전량을 내린다. */
public record GuideRequestListResponse(List<GuideRequestRowResponse> items) {}
