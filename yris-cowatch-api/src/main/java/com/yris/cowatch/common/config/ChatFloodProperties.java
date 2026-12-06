package com.yris.cowatch.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 도배 판정 앱 기본값 — Redis 설정 키가 없을 때(Redis를 새로 띄운 직후 등) 쓴다. 설정 테이블의 기본 행과 같은 값이다.
 *
 * @param defaultWindowMs 제한 시간(ms)
 * @param defaultMaxCount 제한 시간 안에 수락할 수 있는 최대 수
 */
@ConfigurationProperties("yris.chat.flood")
public record ChatFloodProperties(long defaultWindowMs, int defaultMaxCount) {}
