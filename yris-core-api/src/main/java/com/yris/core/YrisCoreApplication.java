package com.yris.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 인증/가이드 서버 진입점.
 *
 * <p>{@code @ConfigurationPropertiesScan}은 배포 설정 바인딩({@code yris.*})을 각 소유 패키지에 두기 위해 켠다 — 설정 클래스를
 * 한 곳에 모으면 소유가 흐려지고, 검증({@code @NotBlank})이 붙은 프로퍼티가 등록되지 않으면 잘못된 설정이 부팅이 아니라 첫 요청에서 드러난다.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class YrisCoreApplication {

  public static void main(String[] args) {
    SpringApplication.run(YrisCoreApplication.class, args);
  }
}
