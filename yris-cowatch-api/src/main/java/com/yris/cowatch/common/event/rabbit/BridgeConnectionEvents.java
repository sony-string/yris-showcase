package com.yris.cowatch.common.event.rabbit;

import com.rabbitmq.client.ShutdownSignalException;
import org.springframework.amqp.rabbit.connection.AbstractConnectionFactory;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionListener;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * 브리지 연결 사건의 첫 수신자 — 연결 팩토리가 초기화되자마자 리스너로 걸려, 다른 리스너보다 먼저 연결 사건을 받아 브리지 수명 빈에 넘긴다.
 *
 * <p>연결 팩토리는 연결이 생기면 리스너를 건 순서대로 부르고, 한 리스너가 예외를 던지면 뒤 리스너를 부르지 않는다. 스프링 자동 선언 리스너(RabbitAdmin)는
 * 선언을 몇 번 다시 해 본 끝에 원 예외를 다시 던지고, 브리지 수명 빈보다 먼저 걸린다(수명 빈이 바인딩을 거쳐 그것에 기댄다). 그 뒤에 걸리면 브로커에는 연결이 열렸는데
 * 브리지 상태가 끊김으로 굳고, 연결 팩토리는 이미 열린 연결을 다시 알리지 않아 되돌아오지 않는다. 자동 선언 리스너는 팩토리를 쓰는 빈이 만들어질 때 걸리므로, 팩토리
 * 초기화 직후에 거는 이 수신자가 앞선다. 발행 연결 팩토리에도 함께 걸린다.
 *
 * <p>받는 쪽은 브리지 수명 빈이 만들어질 때 건다. 그 전에 온 사건은 버린다 — 연결은 기동의 마지막 단계에서 처음 열린다.
 */
public final class BridgeConnectionEvents implements BeanPostProcessor, ConnectionListener {

  private volatile ConnectionListener target;

  /** 사건을 넘겨받을 쪽을 건다. */
  void forwardTo(ConnectionListener target) {
    this.target = target;
  }

  @Override
  public Object postProcessAfterInitialization(Object bean, String beanName) {
    if (bean instanceof AbstractConnectionFactory factory) {
      factory.addConnectionListener(this);
    }
    return bean;
  }

  @Override
  public void onCreate(Connection connection) {
    ConnectionListener current = target;
    if (current != null) {
      current.onCreate(connection);
    }
  }

  @Override
  public void onClose(Connection connection) {
    ConnectionListener current = target;
    if (current != null) {
      current.onClose(connection);
    }
  }

  @Override
  public void onShutDown(ShutdownSignalException signal) {
    ConnectionListener current = target;
    if (current != null) {
      current.onShutDown(signal);
    }
  }
}
