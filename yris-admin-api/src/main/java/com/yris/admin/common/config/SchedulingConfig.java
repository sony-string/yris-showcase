package com.yris.admin.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 주기 작업 활성화 — 이 서버의 첫 예약 작업은 회원 접속 기록 파기다(FDH-296 LD-4).
 *
 * <p>분산 잠금을 두지 않는다. 태스크가 여럿이면 같은 작업이 그 수만큼 돌지만 파기는 멱등이라(이미 지운 행은 다시 걸리지 않는다) 결과가 같다 — 잠금을 들이는 시점은
 * 멱등하지 않은 작업이 생길 때다(core-api {@code SchedulingConfig}와 같은 판단).
 *
 * <p>멱등하지 않은 첫 작업은 같이보기 편성 실행(봇 만들기)이다. 잠금 대신 편성마다 차지 행을 조건부 INSERT·UPDATE 로 잡아 한 태스크만 감독을 부른다
 * ({@code CowatchScheduleDispatchJob}) — 작업 단위가 편성이라 작업 전체를 잠글 필요가 없다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class SchedulingConfig {}
