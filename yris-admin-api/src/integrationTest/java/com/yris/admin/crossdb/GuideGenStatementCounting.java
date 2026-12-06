package com.yris.admin.crossdb;

import javax.sql.DataSource;
import net.ttddyy.dsproxy.support.ProxyDataSourceBuilder;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * 파이프라인 저장소 데이터소스의 커넥션을 계수 프록시로 내준다 — 빈 타입은 그대로다(풀 지표·배선이 타입으로 찾는 자리가 있다). 문장 수 시험이 {@link
 * #COUNTER}로 센다.
 *
 * <p><strong>문장 수 시험은 모두 이 설정 하나를 가져온다.</strong> 가져오는 설정이 다르면 문맥이 따로 뜨고, 문맥 캐시가 한도를 넘어 밀려난 문맥이 닫히면
 * 빈으로 등록된 공용 PostgreSQL 컨테이너까지 멈춰 뒤 시험이 전부 깨진다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class GuideGenStatementCounting {

  /** 계수기 이름 — {@code QueryCountHolder.get(COUNTER)}로 읽는다. */
  public static final String COUNTER = "guideGenCounter";

  @Bean
  static BeanPostProcessor guideGenStatementCounter() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (!"guideGenDataSource".equals(beanName)) {
          return bean;
        }
        DataSource counting =
            ProxyDataSourceBuilder.create((DataSource) bean).name(COUNTER).countQuery().build();
        ProxyFactory factory = new ProxyFactory(bean);
        factory.setProxyTargetClass(true);
        factory.addAdvice(
            (MethodInterceptor)
                invocation -> {
                  if (!"getConnection".equals(invocation.getMethod().getName())) {
                    return invocation.proceed();
                  }
                  Object[] arguments = invocation.getArguments();
                  return arguments.length == 2
                      ? counting.getConnection((String) arguments[0], (String) arguments[1])
                      : counting.getConnection();
                });
        return factory.getProxy();
      }
    };
  }
}
