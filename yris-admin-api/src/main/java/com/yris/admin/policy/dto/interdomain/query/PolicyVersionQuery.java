package com.yris.admin.policy.dto.interdomain.query;

/**
 * 버전 하나 조회.
 *
 * @param slug 경로의 정책 슬러그
 * @param version 경로의 버전 번호
 */
public record PolicyVersionQuery(String slug, int version) {}
