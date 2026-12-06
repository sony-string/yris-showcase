package com.yris.cowatch.common.realtime;

import com.yris.cowatch.RabbitProxies;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.YrisCowatchApplication;
import com.yris.cowatch.common.stub.FixedCatalogTestConfiguration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.amqp.rabbit.connection.AbstractConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 같은 브로커·PostgreSQL·Redis에 붙는 서버를 기본 프로파일로 직접 띄운다 — 서버 간 브리지를 실제 브로커로 보는 테스트용이다.
 *
 * <p>{@code stub} 프로파일이 아니라 고정 방과 조작 입구가 없다. 방은 REST로 만들고, 방의 작품(A1)은 가짜 작품 조회({@link
 * FixedCatalogTestConfiguration})로 준다 — 기본 프로파일의 작품 조회는 작품 표를 읽어 A1이 없다. 감사 주기는 길게 두어 브리지가 부르는 감사만
 * 돌게 하고, 나눠 닫기는 1초로 줄여 컨텍스트를 빨리 닫는다. core 내부 주소는 닫힌 포트로 돌려 닉네임 조회가 곧바로 실패하게 한다(닉네임은 null로 나간다).
 */
final class BridgeServers {

  private BridgeServers() {}

  /**
   * @param properties 더하거나 덮을 속성({@code 이름=값})
   */
  static ConfigurableApplicationContext start(String... properties) {
    return start(new Class<?>[0], properties);
  }

  /**
   * @param sources 앱에 더할 설정 클래스 — 관측 자리({@link BridgeProbes})와 가짜 작품 조회는 늘 들어간다
   * @param properties 더하거나 덮을 속성({@code 이름=값})
   */
  static ConfigurableApplicationContext start(Class<?>[] sources, String... properties) {
    return builder(sources).run(arguments(properties));
  }

  /**
   * 브로커 앞의 프록시를 거쳐 붙는 서버 — 소비 연결과 발행 연결이 서로 다른 프록시를 지나, 한쪽만 늦추거나 끊을 수 있다.
   *
   * <p>소비 연결은 연결 주소를 프록시로 주고, 발행 연결은 {@link PublisherThroughProxy}가 기동 중에 주소를 바꾼다.
   */
  static ConfigurableApplicationContext startThroughProxies(String... properties) {
    return startThroughProxies(new Class<?>[0], properties);
  }

  /**
   * @param sources 앱에 더할 설정 클래스
   * @param properties 더하거나 덮을 속성({@code 이름=값})
   */
  static ConfigurableApplicationContext startThroughProxies(
      Class<?>[] sources, String... properties) {
    String[] all = new String[properties.length + 1];
    all[0] = "spring.rabbitmq.addresses=" + RabbitProxies.address(RabbitProxies.Link.CONSUME);
    System.arraycopy(properties, 0, all, 1, properties.length);
    Class<?>[] withProxy = new Class<?>[sources.length + 1];
    withProxy[0] = PublisherThroughProxy.class;
    System.arraycopy(sources, 0, withProxy, 1, sources.length);
    return start(withProxy, all);
  }

  /** 발행 연결의 주소만 발행 쪽 프록시로 바꾼다. 연결은 기동의 마지막 단계에서 처음 열리므로 빈이 만들어질 때 바꾸면 늦지 않다. */
  static class PublisherThroughProxy {

    PublisherThroughProxy(ConnectionFactory connectionFactory) {
      ((AbstractConnectionFactory) connectionFactory.getPublisherConnectionFactory())
          .setAddresses(RabbitProxies.address(RabbitProxies.Link.PUBLISH));
    }
  }

  /** 프로파일을 직접 고르는 테스트용. */
  static SpringApplicationBuilder builder(Class<?>[] sources) {
    Class<?>[] all = new Class<?>[sources.length + 3];
    all[0] = YrisCowatchApplication.class;
    all[1] = BridgeProbes.class;
    all[2] = FixedCatalogTestConfiguration.class;
    System.arraycopy(sources, 0, all, 3, sources.length);
    return new SpringApplicationBuilder(all);
  }

  /** 공유 컨테이너 접속 인자에 기본 속성과 테스트가 준 속성을 얹는다 — 같은 이름은 뒤의 것이 이긴다. */
  static String[] arguments(String... properties) {
    return argumentsWithout(Set.of(), properties);
  }

  /**
   * {@link #arguments}와 같되 공유 컨테이너 접속 인자 중 그 속성은 넣지 않는다 — 설정 파일의 매핑(예: prod의 환경 변수 자리표시자)이 명령행 인자에
   * 가리지 않게.
   */
  static String[] argumentsWithout(Set<String> fixtureProperties, String... properties) {
    Map<String, String> merged = new LinkedHashMap<>();
    for (String argument : TestcontainersConfiguration.connectionArguments()) {
      put(merged, argument.substring(2));
    }
    fixtureProperties.forEach(merged::remove);
    put(merged, "server.port=0");
    put(merged, "yris.realtime.audit.period=1h");
    put(merged, "yris.realtime.drain.duration=1s");
    put(merged, "yris.core.internal-base-url=http://127.0.0.1:1");
    for (String property : properties) {
      put(merged, property);
    }
    List<String> arguments = new ArrayList<>();
    merged.forEach((name, value) -> arguments.add("--" + name + "=" + value));
    return arguments.toArray(String[]::new);
  }

  static int port(ConfigurableApplicationContext context) {
    return context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
  }

  private static void put(Map<String, String> target, String property) {
    int equals = property.indexOf('=');
    target.put(property.substring(0, equals), property.substring(equals + 1));
  }
}
