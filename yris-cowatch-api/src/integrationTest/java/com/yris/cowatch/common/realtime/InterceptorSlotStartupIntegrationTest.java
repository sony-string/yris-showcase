package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.YrisCowatchApplication;
import com.yris.cowatch.common.realtime.outside.OutsideInterceptors;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** 방 담당 인터셉터 자리 지킴 — 밖 패키지 인터셉터가 목적지 판정 이하 순번을 쓰면 앱이 뜨지 않는다. */
class InterceptorSlotStartupIntegrationTest {

  @Test
  @DisplayName("방 담당 패키지 밖 인터셉터가 순번 90을 쓰면 그 클래스와 순번을 밝히며 기동이 멈춘다")
  void refusesOutsideInterceptorInRoomSlot() {
    SpringApplicationBuilder app =
        new SpringApplicationBuilder(
                YrisCowatchApplication.class, OutsideInterceptors.EarlyConfig.class)
            .profiles("stub");
    String[] args =
        Stream.concat(
                Arrays.stream(TestcontainersConfiguration.connectionArguments()),
                Stream.of("--server.port=0"))
            .toArray(String[]::new);

    assertThatThrownBy(() -> app.run(args).close())
        .rootCause()
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(OutsideInterceptors.Early.class.getName())
        .hasMessageContaining("순번 90");
  }

  @Test
  @DisplayName("방 담당 패키지 밖 인터셉터를 @Bean 메서드의 순번 90으로 올리면 등록 순서로 가려 기동이 멈춘다")
  void refusesOutsideInterceptorOrderedByBeanMethod() {
    SpringApplicationBuilder app =
        new SpringApplicationBuilder(
                YrisCowatchApplication.class, OutsideInterceptors.MethodOrderedConfig.class)
            .profiles("stub");
    String[] args =
        Stream.concat(
                Arrays.stream(TestcontainersConfiguration.connectionArguments()),
                Stream.of("--server.port=0"))
            .toArray(String[]::new);

    assertThatThrownBy(() -> app.run(args).close())
        .rootCause()
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(OutsideInterceptors.Unordered.class.getName())
        .hasMessageContaining("등록 순서");
  }
}
