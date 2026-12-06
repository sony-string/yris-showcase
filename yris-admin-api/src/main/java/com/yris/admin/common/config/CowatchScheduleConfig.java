package com.yris.admin.common.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 같이보기 편성 실행 배선 — 설정 묶음 하나({@link CowatchScheduleProperties}).
 *
 * <p>감독·core 클라이언트는 시계 봇 배선({@link CowatchBotConfig})의 것을 그대로 쓴다. 감독 설정이 비면 편성 실행은 아무것도 하지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CowatchScheduleProperties.class)
public class CowatchScheduleConfig {}
