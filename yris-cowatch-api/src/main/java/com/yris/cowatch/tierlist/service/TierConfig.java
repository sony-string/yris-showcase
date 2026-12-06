package com.yris.cowatch.tierlist.service;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 티어표 설정값 등록. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({TierProperties.class, TierWebPageProperties.class})
class TierConfig {}
