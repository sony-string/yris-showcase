package com.yris.cowatch;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.ToxiproxyClient;
import eu.rekawek.toxiproxy.model.Toxic;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.testcontainers.toxiproxy.ToxiproxyContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 브로커 앞에 세운 프록시 둘 — 서버의 소비 연결과 발행 연결을 따로 늦추거나 끊는다.
 *
 * <p>브로커 자체를 멈추면 두 연결이 함께 끊기고 같은 브로커를 쓰는 다른 컨텍스트까지 흔들린다. 한쪽 연결만 느리게·조용히 끊기게 하려면 그 연결만 프록시를 거치게 하고
 * 프록시에 장애를 건다. 프록시를 거치게 하는 일(연결 주소 바꾸기)은 테스트가 한다 — 운영 설정과 코드는 그대로다.
 *
 * <p>프록시 컨테이너는 처음 쓸 때 한 번 뜬다. 장애를 건 테스트는 {@code finally}에서 {@link #restore(Link)}를 부른다.
 */
public final class RabbitProxies {

  /** 프록시가 끼어드는 연결. */
  public enum Link {
    /** 소비 연결(선언·바인드·소비). */
    CONSUME(8666),
    /** 발행 연결(실시간·제어 발행). */
    PUBLISH(8667);

    private final int port;

    Link(int port) {
      this.port = port;
    }
  }

  private static final int BROKER_PORT = 5672;
  private static final String LATENCY = "latency";
  private static final String BLACKHOLE = "blackhole";

  private RabbitProxies() {}

  /** 처음 쓸 때 컨테이너와 프록시 둘을 만든다. */
  private static final class Holder {

    static final ToxiproxyContainer CONTAINER =
        new ToxiproxyContainer(DockerImageName.parse("ghcr.io/shopify/toxiproxy:2.12.0"))
            .withNetwork(TestcontainersConfiguration.NETWORK);

    static final Proxy CONSUME;
    static final Proxy PUBLISH;

    static {
      CONTAINER.start();
      ToxiproxyClient client = new ToxiproxyClient(CONTAINER.getHost(), CONTAINER.getControlPort());
      try {
        String upstream = TestcontainersConfiguration.RABBIT_ALIAS + ":" + BROKER_PORT;
        CONSUME = client.createProxy("consume", "0.0.0.0:" + Link.CONSUME.port, upstream);
        PUBLISH = client.createProxy("publish", "0.0.0.0:" + Link.PUBLISH.port, upstream);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    }

    static Proxy proxy(Link link) {
      return link == Link.CONSUME ? CONSUME : PUBLISH;
    }
  }

  /**
   * @return 그 프록시의 {@code 호스트:포트} — 서버의 연결 주소로 넣는다
   */
  public static String address(Link link) {
    return Holder.CONTAINER.getHost() + ":" + Holder.CONTAINER.getMappedPort(link.port);
  }

  /** 브로커에서 서버로 오는 응답을 늦춘다 — 바인드 확인·발행 확인이 그만큼 늦게 온다. */
  public static void delayResponses(Link link, long millis) {
    try {
      removeIfPresent(link, LATENCY);
      Holder.proxy(link).toxics().latency(LATENCY, ToxicDirection.DOWNSTREAM, millis);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 연결은 둔 채 양쪽 데이터를 모두 삼킨다 — 응답 없이 끊긴 연결이다. 서버는 하트비트가 끊긴 것으로만 알 수 있다. */
  public static void swallow(Link link) {
    try {
      removeIfPresent(link, BLACKHOLE + "-down");
      removeIfPresent(link, BLACKHOLE + "-up");
      Holder.proxy(link).toxics().timeout(BLACKHOLE + "-down", ToxicDirection.DOWNSTREAM, 0);
      Holder.proxy(link).toxics().timeout(BLACKHOLE + "-up", ToxicDirection.UPSTREAM, 0);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 그 프록시를 거치는 연결을 곧바로 끊고 새 연결도 받지 않는다. */
  public static void cut(Link link) {
    try {
      Holder.proxy(link).disable();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 그 프록시를 거치는 연결을 끊고 곧바로 다시 받는다 — 걸어 둔 지연은 그대로 남아, 느린 브로커에 다시 붙는 상황이 된다. */
  public static void dropConnections(Link link) {
    try {
      Holder.proxy(link).disable();
      Holder.proxy(link).enable();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** 건 장애를 모두 걷고 프록시를 다시 연다. */
  public static void restore(Link link) {
    try {
      for (Toxic toxic : Holder.proxy(link).toxics().getAll()) {
        toxic.remove();
      }
      Holder.proxy(link).enable();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void removeIfPresent(Link link, String name) throws IOException {
    for (Toxic toxic : Holder.proxy(link).toxics().getAll()) {
      if (toxic.getName().equals(name)) {
        toxic.remove();
      }
    }
  }
}
