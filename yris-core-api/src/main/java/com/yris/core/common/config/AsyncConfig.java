package com.yris.core.common.config;

import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 응답 경로 밖에서 도는 작업의 실행기.
 *
 * <p>공용 실행기를 두지 않고 <b>용도별로</b> 둔다 — 한 풀을 나눠 쓰면 한 종류의 작업이 느려질 때 다른 종류까지 대기에 갇힌다.
 *
 * <p>문의 알림용 풀이 작은 것은 의도다: 접수는 드물고 알림은 접수의 성립 조건이 아니다. 대기열이 차면 기다리게 하는 대신 버리고 기록한다 — 알림을 기다리느라 접수
 * 응답이 늦어지는 것이 더 나쁘고, 놓친 알림의 대안(어드민 목록)이 이미 있다.
 *
 * <p>회원가입 알림 풀도 같은 이유로 작고, 넘치면 버린다.
 */
@Slf4j
@Configuration
@EnableAsync
public class AsyncConfig {

  @Bean
  public Executor inquiryNotificationExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(2);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("inquiry-notify-");
    executor.setRejectedExecutionHandler(
        (task, rejectedExecutor) ->
            log.error("inquiry.notify.failed — 알림 대기열이 가득 차 발송을 버렸다(대기열 100)"));
    executor.initialize();
    return executor;
  }

  @Bean
  public Executor signupNotificationExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(1);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("signup-notify-");
    executor.setRejectedExecutionHandler(
        (task, rejectedExecutor) ->
            log.warn("signup.slack.notify.failed — 알림 대기열이 가득 차 발송을 버렸다(대기열 100)"));
    executor.initialize();
    return executor;
  }

  /**
   * Langfuse 기록 전송({@code LangfuseExporter}) — LLM 호출 관측을 응답 경로 밖에서 보낸다.
   *
   * <p>스레드 하나·대기열 100이다. 넘치면 거절하고, 기록기가 그 거절을 받아 WARN 한 줄로 버린다 — 관측 때문에 요청을 기다리게 하지 않는다. 스레드는 첫 기록이
   * 들어올 때 뜨므로 기록이 꺼진 환경에선 생기지 않는다.
   *
   * <p>종료 때는 쌓인 기록을 전송 제한 시간(5초)까지만 기다려 보낸다 — 종료 직전 판정의 기록이 빠지지 않게 하되, Langfuse가 멈춰 있어도 종료가 그 이상
   * 늘어지지 않는다.
   */
  @Bean
  public Executor langfuseExportExecutor() {
    ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    executor.setCorePoolSize(1);
    executor.setMaxPoolSize(1);
    executor.setQueueCapacity(100);
    executor.setThreadNamePrefix("langfuse-export-");
    executor.setWaitForTasksToCompleteOnShutdown(true);
    executor.setAwaitTerminationSeconds(5);
    executor.initialize();
    return executor;
  }
}
