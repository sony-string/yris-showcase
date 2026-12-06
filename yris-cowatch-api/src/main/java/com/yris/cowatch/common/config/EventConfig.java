package com.yris.cowatch.common.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.SimpleApplicationEventMulticaster;
import org.springframework.context.support.AbstractApplicationContext;

/**
 * 서버 안 사건의 리스너 예외를 발행자에게 올리지 않는다.
 *
 * <p>방 생성·입장은 커밋 뒤에 사건({@code RoomCreated} 등)을 내고, 그 사건을 받는 쪽은 동기화·채팅처럼 다른 영역이다. 리스너 하나의 예외가 발행자로
 * 올라오면 이미 커밋된 생성이 5xx로 응답되고 뒤 리스너가 돌지 않는다. 그래서 리스너 예외는 ERROR 로그로 남기고 다음 리스너로 넘어간다 — 멀티캐스터는 오류 처리기가
 * 있으면 예외를 넘기지 않고 계속 돈다.
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
public class EventConfig {

  /**
   * 이름이 곧 계약이다 — 컨텍스트는 이 이름의 빈이 있으면 기본 멀티캐스터 대신 쓴다.
   *
   * @param beanFactory 리스너 빈을 찾는 데 쓴다
   */
  @Bean(name = AbstractApplicationContext.APPLICATION_EVENT_MULTICASTER_BEAN_NAME)
  public SimpleApplicationEventMulticaster applicationEventMulticaster(BeanFactory beanFactory) {
    SimpleApplicationEventMulticaster multicaster =
        new SimpleApplicationEventMulticaster(beanFactory);
    multicaster.setErrorHandler(
        failure -> log.error("event listener failed — publisher continues", failure));
    return multicaster;
  }
}
