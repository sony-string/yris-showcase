package com.yris.core.guide.dto.interdomain.query;

import java.util.List;

/** 가이드 열람 가능 여부를 물을 작품들 — 목록 한 응답에 든 작품 전부를 한 번에 묻는다. */
public record GuideViewabilityQuery(List<Long> animeIds) {}
