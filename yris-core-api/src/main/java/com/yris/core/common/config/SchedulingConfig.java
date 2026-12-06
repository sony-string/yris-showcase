package com.yris.core.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 주기 작업 활성화.
 *
 * <p>태스크가 여러 개면 같은 잡이 그 수만큼 돈다. 지금 도는 잡은 전부 멱등이라 중복 실행을 분산 잠금으로 막지 않는다 — 파기 잡(비회원 회신 이메일·비회원 가이드
 * 요청·조회 집계와 순위 스냅숏)은 이미 지운 행이 다시 걸리지 않고, 순위 스냅숏·좋아요 하루 스냅숏은 칸(시각·날짜)이 기본 키라 두 번 써도 한 벌이다. 잠금을 들이는
 * 시점은 멱등하지 않은 잡이 생길 때다.
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {}
