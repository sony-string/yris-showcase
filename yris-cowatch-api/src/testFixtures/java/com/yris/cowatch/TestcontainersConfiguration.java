package com.yris.cowatch;

import java.io.IOException;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.Container;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 전 테스트 계층이 공유하는 PostgreSQL·Redis·DynamoDB Local·RabbitMQ 공급자.
 *
 * <p>테스트 DB는 계층을 가리지 않고 PostgreSQL 하나다({@code yris-docs/context/backend/testing.md}). 임베디드 DB는
 * 클래스패스에 없으므로, 이 설정을 빠뜨린 테스트는 조용히 다른 엔진으로 폴백하지 않고 부팅 실패로 드러난다.
 *
 * <p>Redis가 여기 함께 있는 이유는 방 정본·로비 집합·채팅 재전송 확인 키가 Redis에 살기 때문이다 — 컨테이너 없이 돌리면 그 동작을 검증할 수 없다.
 * DynamoDB Local은 채팅 메시지 저장소다. RabbitMQ는 서버 간 브리지의 브로커다 — {@code stub}이 아닌 프로파일의 컨텍스트는 전부 실제 브로커에
 * 붙는다({@code stub}은 브로커를 쓰지 않아 붙지 않는다). CI에 서비스 선언을 두지 않는 것도 PostgreSQL과 같은 이유다 — 테스트가 자기 의존을 직접 들고
 * 다닌다.
 *
 * <p>컨테이너는 {@code static final} 싱글턴이라 JVM당 1개다 — Spring 테스트 컨텍스트가 늘어도 컨테이너 수는 늘지 않는다. 각 컨테이너는 처음 쓸
 * 때 뜬다 — 슬라이스·Redis 단위 테스트만 도는 {@code test} JVM은 PostgreSQL·Redis만 띄우고, 쓰지 않는 DynamoDB Local·브로커는
 * 띄우지 않는다. 네 개를 모두 쓰는 통합 테스트 JVM은 시작할 때 {@link #startAll()}로 한꺼번에 띄운다. Testcontainers reuse는 {@code
 * ~/.testcontainers.properties} 옵트인이 필요해 CI에서 동작하지 않으므로 정본 구성이 아니다(로컬 개발자의 선택 최적화로만 허용).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

  /**
   * 논리 DB 이름은 운영과 같은 {@code yris_cowatch}다.
   *
   * <p>최대 연결 수를 기본 100에서 올린다. 캐시된 테스트 컨텍스트마다 연결 풀(최대 10)을 들고 있어서, 컨텍스트가 열 개를 넘으면 기본값으로는 뒤에 뜨는 컨텍스트가
   * 연결을 얻지 못해 기동에 실패한다.
   */
  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(DockerImageName.parse("postgres:17-alpine"))
          .withDatabaseName("yris_cowatch")
          .withUsername("yris")
          .withPassword("yris")
          .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=500");

  /** 6379는 Boot가 접속 정보를 매핑하는 기준 포트다. */
  private static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private static final GenericContainer<?> DYNAMODB =
      new GenericContainer<>(DockerImageName.parse("amazon/dynamodb-local:2.5.2"))
          .withExposedPorts(8000);

  /** 브로커 앞에 프록시를 세우는 테스트({@link RabbitProxies})가 같은 네트워크에서 브로커를 이름으로 찾는다. */
  static final Network NETWORK = Network.newNetwork();

  /** {@link #NETWORK} 안에서 브로커를 가리키는 이름. */
  static final String RABBIT_ALIAS = "rabbit";

  /** 운영 브로커 엔진과 같은 major.minor다 — 큐 유형·배타 큐 규칙이 버전마다 다르다. */
  private static final RabbitMQContainer RABBIT =
      new RabbitMQContainer(DockerImageName.parse("rabbitmq:4.3"))
          .withNetwork(NETWORK)
          .withNetworkAliases(RABBIT_ALIAS);

  /** 풀린 Redis가 PING에 답하기를 기다리는 상한. */
  private static final Duration REDIS_READY_TIMEOUT = Duration.ofSeconds(10);

  /**
   * 네 컨테이너를 병렬로 띄운다 — 순서대로 띄우면 기동 시간이 더해지지만, 병렬이면 가장 느린 브로커 하나만큼만 걸린다. 이미 뜬 컨테이너는 건너뛴다.
   *
   * <p>네 개를 모두 쓰는 통합 테스트 JVM이 시작할 때 부른다({@code IntegrationTestSession}).
   */
  public static synchronized void startAll() {
    Startables.deepStart(POSTGRES, REDIS, DYNAMODB, RABBIT).join();
  }

  /** 처음 쓸 때 띄운다. 접속 정보를 읽는 모든 경로가 이것을 거친다. */
  private static synchronized <T extends GenericContainer<?>> T started(T container) {
    container.start();
    return container;
  }

  /**
   * Redis를 잠시 멈춘다 — 연결은 살아 있지만 응답이 없는 장애. 테스트는 {@code finally}에서 {@link #unpauseRedis()}를 부른다.
   *
   * <p>컨테이너를 모든 테스트가 공유하므로 멈춘 동안 다른 테스트가 돌지 않아야 한다(테스트는 순차 실행).
   */
  public static void pauseRedis() {
    DockerClientFactory.instance()
        .client()
        .pauseContainerCmd(started(REDIS).getContainerId())
        .exec();
  }

  public static void unpauseRedis() {
    DockerClientFactory.instance().client().unpauseContainerCmd(REDIS.getContainerId()).exec();
    awaitRedisPing();
  }

  /** DynamoDB Local을 잠시 멈춘다 — 응답이 오지 않는 저장소. */
  public static void pauseDynamoDb() {
    DockerClientFactory.instance()
        .client()
        .pauseContainerCmd(started(DYNAMODB).getContainerId())
        .exec();
  }

  public static void unpauseDynamoDb() {
    DockerClientFactory.instance().client().unpauseContainerCmd(DYNAMODB.getContainerId()).exec();
    settle();
  }

  /**
   * PostgreSQL을 잠시 멈춘다 — 헬스가 DB를 보지 않는다는 것을 확인하는 테스트용. 테스트는 {@code finally}에서 {@link
   * #unpausePostgres()}를 부른다.
   */
  public static void pausePostgres() {
    DockerClientFactory.instance()
        .client()
        .pauseContainerCmd(started(POSTGRES).getContainerId())
        .exec();
  }

  public static void unpausePostgres() {
    DockerClientFactory.instance().client().unpauseContainerCmd(POSTGRES.getContainerId()).exec();
    settle();
  }

  /** 브로커에 직접 붙는 테스트(원시 메시지 발행·다른 계정 접속)가 쓰는 주소. */
  public static String rabbitHost() {
    return started(RABBIT).getHost();
  }

  public static int rabbitPort() {
    return started(RABBIT).getAmqpPort();
  }

  public static String rabbitUsername() {
    return started(RABBIT).getAdminUsername();
  }

  public static String rabbitPassword() {
    return started(RABBIT).getAdminPassword();
  }

  /**
   * 브로커 컨테이너에서 {@code rabbitmqctl}을 돌린다 — 연결 끊기·앱 멈춤·발행 차단 같은 장애 주입과 큐·바인딩 조회에 쓴다.
   *
   * <p>브로커를 모든 테스트가 공유하므로, 상태를 바꾼 테스트는 {@code finally}에서 되돌린다({@code stop_app} 뒤 {@code start_app},
   * 메모리 워터마크, 권한).
   *
   * @return 표준 출력
   * @throws IllegalStateException 명령이 실패하면
   */
  public static String rabbitCtl(String... arguments) {
    String[] command = new String[arguments.length + 1];
    command[0] = "rabbitmqctl";
    System.arraycopy(arguments, 0, command, 1, arguments.length);
    try {
      Container.ExecResult result = started(RABBIT).execInContainer(command);
      if (result.getExitCode() != 0) {
        throw new IllegalStateException(
            "rabbitmqctl " + String.join(" ", arguments) + " 실패: " + result.getStderr());
      }
      return result.getStdout();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /** Spring 컨텍스트 없이 Redis에 붙는 테스트(스크립트 단위 테스트)가 쓰는 주소. */
  public static String redisHost() {
    return started(REDIS).getHost();
  }

  public static int redisPort() {
    return started(REDIS).getMappedPort(6379);
  }

  /** DynamoDB Local 주소 — 스프링 컨텍스트 없이 클라이언트를 직접 만드는 테스트(채팅 표 도구)용이다. */
  public static String dynamoDbEndpoint() {
    return "http://" + started(DYNAMODB).getHost() + ":" + DYNAMODB.getMappedPort(8000);
  }

  /** 이 설정을 가져오지 않고 공유 컨테이너에 붙는 앱의 접속 인자 — 앱을 직접 띄우고 닫는 테스트(종료 드레인)용이다. */
  public static String[] connectionArguments() {
    startAll();
    return new String[] {
      "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
      "--spring.datasource.username=" + POSTGRES.getUsername(),
      "--spring.datasource.password=" + POSTGRES.getPassword(),
      "--spring.data.redis.host=" + REDIS.getHost(),
      "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
      "--yris.chat.dynamodb.endpoint=http://"
          + DYNAMODB.getHost()
          + ":"
          + DYNAMODB.getMappedPort(8000),
      "--spring.rabbitmq.host=" + RABBIT.getHost(),
      "--spring.rabbitmq.port=" + RABBIT.getAmqpPort(),
      "--spring.rabbitmq.username=" + RABBIT.getAdminUsername(),
      "--spring.rabbitmq.password=" + RABBIT.getAdminPassword()
    };
  }

  /**
   * 멈춘 동안 쌓인 요청이 처리되기를 기다린다. 클라이언트가 제한 시간으로 포기한 쓰기도 서버는 풀린 뒤 처리하므로, 기다리지 않으면 다음 테스트의 정리 뒤에 늦은 쓰기가
   * 섞인다.
   *
   * <p>PostgreSQL·DynamoDB Local은 연결마다 따로 처리해 "새 요청에 답했다"가 "쌓인 요청이 끝났다"를 뜻하지 않으므로 고정 시간을 기다린다.
   * Redis는 {@link #awaitRedisPing()}이 신호로 기다린다.
   */
  private static void settle() {
    try {
      Thread.sleep(1_000);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * 풀린 Redis가 멈춘 동안 쌓인 명령을 처리할 때까지 기다린다.
   *
   * <p>Redis는 명령을 스레드 하나가 이벤트 루프로 처리한다. 멈춘 동안 쌓인 명령은 풀린 직후 첫 루프에서 이미 소켓에 있고, 풀린 뒤 컨테이너 안에서 새로 연 연결의
   * PING은 그보다 뒤 루프에서 읽힌다 — PING에 답이 오면 쌓인 명령(클라이언트가 제한 시간으로 포기한 쓰기 포함)은 처리가 끝났다.
   */
  private static void awaitRedisPing() {
    long deadline = System.nanoTime() + REDIS_READY_TIMEOUT.toNanos();
    try {
      while (!"PONG".equals(REDIS.execInContainer("redis-cli", "ping").getStdout().strip())) {
        if (System.nanoTime() > deadline) {
          throw new IllegalStateException("풀린 Redis가 " + REDIS_READY_TIMEOUT + " 안에 PING에 답하지 않았다");
        }
        Thread.sleep(10);
      }
    } catch (IOException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  /**
   * 네 컨테이너의 접속 정보를 속성으로 넣는다 — 컨테이너 자체는 빈으로 올리지 않는다.
   *
   * <p>컨테이너를 빈으로 두면 컨텍스트가 닫힐 때 Boot가 컨테이너를 멈춘다. 테스트 컨텍스트 캐시가 한도를 넘어 오래된 컨텍스트를 닫으면 공유 싱글턴이 멈추고, 다음
   * 컨텍스트가 새 포트로 다시 띄워 캐시에 남은 옛 컨텍스트의 연결이 전부 끊긴다(그 컨텍스트를 다시 쓰는 클래스가 통째로 실패한다). 속성만 넣으면 컨테이너는 JVM이 끝날
   * 때까지 그대로다. DynamoDB는 Boot가 접속 정보를 모르므로 {@code yris.chat.dynamodb.endpoint}를 직접 넣는다 — 메인 {@code
   * ChatDynamoDbConfig}의 제한 시간·재시도 설정이 테스트에서도 그대로 걸린다. {@code stub} 프로파일의 컨텍스트는 브로커 자동 구성이 빠져 있어
   * 브로커 접속 속성을 쓰지 않는다.
   */
  @Bean
  DynamicPropertyRegistrar containerConnections() {
    return registry -> {
      registry.add("spring.datasource.url", () -> started(POSTGRES).getJdbcUrl());
      registry.add("spring.datasource.username", () -> started(POSTGRES).getUsername());
      registry.add("spring.datasource.password", () -> started(POSTGRES).getPassword());
      registry.add("spring.data.redis.host", () -> started(REDIS).getHost());
      registry.add("spring.data.redis.port", () -> started(REDIS).getMappedPort(6379));
      registry.add(
          "yris.chat.dynamodb.endpoint",
          () -> {
            GenericContainer<?> dynamo = started(DYNAMODB);
            return "http://" + dynamo.getHost() + ":" + dynamo.getMappedPort(8000);
          });
      registry.add("spring.rabbitmq.host", () -> started(RABBIT).getHost());
      registry.add("spring.rabbitmq.port", () -> started(RABBIT).getAmqpPort());
      registry.add("spring.rabbitmq.username", () -> started(RABBIT).getAdminUsername());
      registry.add("spring.rabbitmq.password", () -> started(RABBIT).getAdminPassword());
    };
  }

  /**
   * 정리 헬퍼는 이 설정을 {@code @Import}한 테스트 컨텍스트에만 붙인다.
   *
   * <p>{@code @Component}로 두면 {@code com.yris.cowatch} 컴포넌트 스캔에 걸려, testFixtures가 test 런타임 클래스패스인
   * {@code ./gradlew bootTestRun}(로컬 실행) 컨텍스트에도 "전 테이블 TRUNCATE" 빈이 올라간다. 테스트 수단은 테스트 컨텍스트에만 있어야
   * 한다.
   */
  @Bean
  DatabaseCleaner databaseCleaner(DataSource dataSource) {
    return new DatabaseCleaner(new JdbcTemplate(dataSource));
  }
}
