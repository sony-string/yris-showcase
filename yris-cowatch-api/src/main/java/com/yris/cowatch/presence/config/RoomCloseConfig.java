package com.yris.cowatch.presence.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 빈 방·회차 완료 종료 설정값을 올린다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RoomCloseProperties.class)
public class RoomCloseConfig {}
