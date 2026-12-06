package com.yris.admin.cowatch.dto.interdomain.result;

/** 넷플릭스 {@code Videos} 등록 쿼리 설정 — 화면이 어드민 확장의 수집 요청에 싣는다(LD-4). */
public record NetflixConfigResult(String videosQueryId, int videosQueryVersion) {}
