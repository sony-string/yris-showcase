package com.yris.cowatch.room.service;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 방 도메인·로비 설정값을 올린다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({RoomProperties.class, LobbyProperties.class})
public class RoomConfig {}
