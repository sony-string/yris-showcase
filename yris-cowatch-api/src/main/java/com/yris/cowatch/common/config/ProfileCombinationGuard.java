package com.yris.cowatch.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * {@code stub} 프로파일이 qa·prod와 함께 켜지면 기동을 멈춘다.
 *
 * <p>{@code stub}은 모든 origin에 CORS를 열고, 서버의 서명 키로 아무 고정 사용자의 액세스 토큰이나 발급하는 입구를 연다. 운영 서명 키와 함께 뜨면
 * 누구나 core 사용자처럼 서명된 토큰을 받아 간다 — 배포 설정 실수 하나가 인증 전체를 무너뜨리지 않게 이중으로 막는다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("stub & (qa | prod)")
public class ProfileCombinationGuard {

  ProfileCombinationGuard() {
    throw new IllegalStateException("stub 프로파일은 qa·prod 프로파일과 함께 켤 수 없습니다.");
  }
}
