package com.yris.cowatch.common.realtime;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.YrisCowatchApplication;
import java.util.Arrays;
import java.util.stream.Stream;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** 같은 PostgreSQL·Redis에 붙는 서버 컨텍스트를 직접 띄운다 — 서버 두 대를 흉내 내는 테스트용. {@code stub} 프로파일, 임의 포트. */
final class TwoServers {

  private TwoServers() {}

  /**
   * @param properties 더할 속성({@code 이름=값}) — 명령행 인자로 넘겨 application.yaml보다 세다
   */
  static ConfigurableApplicationContext start(String... properties) {
    return start(new Class<?>[0], properties);
  }

  /**
   * @param sources 앱에 더할 설정 클래스(관측 자리 등)
   * @param properties 더할 속성({@code 이름=값})
   */
  static ConfigurableApplicationContext start(Class<?>[] sources, String... properties) {
    String[] args =
        Stream.of(
                Arrays.stream(TestcontainersConfiguration.connectionArguments()),
                Stream.of("--server.port=0"),
                Arrays.stream(properties).map(property -> "--" + property))
            .flatMap(s -> s)
            .toArray(String[]::new);
    Class<?>[] all = new Class<?>[sources.length + 1];
    all[0] = YrisCowatchApplication.class;
    System.arraycopy(sources, 0, all, 1, sources.length);
    return new SpringApplicationBuilder(all).profiles("stub").run(args);
  }

  static int port(ConfigurableApplicationContext context) {
    return context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
  }
}
