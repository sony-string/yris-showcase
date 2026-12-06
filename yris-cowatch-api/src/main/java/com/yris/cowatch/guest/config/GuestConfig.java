package com.yris.cowatch.guest.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 비회원 도메인 설정값. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GuestPurgeProperties.class)
public class GuestConfig {}
