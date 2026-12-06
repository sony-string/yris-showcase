package com.yris.cowatch.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 채팅 테스트 클라이언트 {@code /stub/chat-test/} — 익스텐션 없이 채팅 계약을 재현하는 한 장짜리 페이지.
 *
 * <p>파일은 Spring 기본 정적 위치({@code static/})가 아닌 {@code stub-static/}에 둔다. 그래야 {@code stub} 프로파일이 꺼진
 * 운영에서 이 경로가 404다.
 */
@Configuration(proxyBeanMethods = false)
@Profile("stub")
public class ChatTestClientConfig implements WebMvcConfigurer {

  @Override
  public void addResourceHandlers(ResourceHandlerRegistry registry) {
    registry
        .addResourceHandler("/stub/chat-test/**")
        .addResourceLocations("classpath:/stub-static/chat-test/");
  }

  @Override
  public void addViewControllers(ViewControllerRegistry registry) {
    registry.addRedirectViewController("/stub/chat-test", "/stub/chat-test/");
    registry
        .addViewController("/stub/chat-test/")
        .setViewName("forward:/stub/chat-test/index.html");
  }
}
