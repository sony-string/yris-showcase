package com.yris.core.common.observability;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Langfuse 기록기 — LLM 호출 하나({@link LangfuseGeneration})를 OpenTelemetry span 하나로 만들어 Langfuse의 OTel
 * 엔드포인트에 보낸다. span 하나가 곧 트레이스 하나다.
 *
 * <p><b>전송 형식</b>: {@code POST {base}/api/public/otel/v1/traces}에 OTLP/HTTP JSON 본문, Basic
 * 인증({@code public:secret}), 헤더 {@code x-langfuse-ingestion-version: 4}(없으면 Langfuse v4 화면에 최대 10분
 * 늦게 보인다). span 속성 이름은 Langfuse Python SDK v4(yris-chatbot-api 가이드 챗봇이 쓴다 — {@code
 * langfuse/_client/attributes.py})가 다는 것과 같다.
 *
 * <p>AI 레포의 반출기(chatbot-api 회차 추론 {@code app/episode_recall/trace.py}·guide-generator {@code
 * observability/langfuse.py})는 옛 수집 API({@code POST /api/public/ingestion})를 쓴다. 그 길을 따르지 않은 것은
 * Langfuse Cloud가 그 API를 2026-11-16에 없애기 때문이다(SDK 4.17의 폐기 안내). OTel 엔드포인트는 SDK v4가 쓰는 길이고 JSON 본문도
 * 받는다.
 *
 * <p><b>OpenTelemetry SDK를 들이지 않는다.</b> 이미지의 Datadog 에이전트가 OpenTelemetry API를 자기 트레이서에 잇고 있다({@link
 * RequestSignal}). SDK를 전역으로 등록하면 그 연결이 바뀌고, 전역이 아니어도 지금 컨텍스트의 Datadog span을 부모로 물려받지 않게 따로 끊어야 한다.
 * 보낼 것은 span 하나뿐이라 OTLP JSON을 이 파일의 record로 직접 만들어 RestClient로 보낸다 — 전역 상태를 건드리지 않고 의존성도 늘지
 * 않는다(SDK·OTLP 내보내기·전송 구현 세 묶음이 빠진다).
 *
 * <p><b>본 흐름을 막지 않는다.</b> {@link #export}는 전용 실행기({@code langfuseExportExecutor}, 스레드 하나)에 넣기만 하고
 * 돌아가며 예외를 내지 않는다. 기록 조립·직렬화·전송은 전부 그 스레드에서 한다. 실패는 다시 보내지 않고 WARN 한 줄에 원인 종류만 남긴다 — chatbot-api
 * 반출기와 같다(SPEC-FDH-112-api §2.7 4). 대기열이 차 있으면 버린다.
 *
 * <p><b>트레이스 ID는 부르는 쪽이 정한다</b>({@link #newTraceId()}로 뽑아 {@link #export}에 넘긴다). 부르는 쪽이 보내기 전에 그
 * ID를 장부에 적어 두어야 나중에 그 기록을 지울 수 있기 때문이다(닉네임 AI 판정 — SPEC-FDH-327-api §3.6). span ID는 전송 스레드가 뽑는다.
 *
 * <p><b>기록 지우기</b>({@link #deleteTraces})는 동기다 — 하루 한 번 도는 삭제 잡이 결과를 보고 자기 장부를 지워야 해서다. 같은
 * 클라이언트(인증·제한 시간)를 쓴다. 이 패키지는 HTTP만 맡고, 무엇을 지울지 고르는 장부와 트랜잭션은 부르는 도메인에 있다(구조 규칙상 {@code common}엔
 * 저장소·트랜잭션을 두지 않는다).
 *
 * <p>꺼져 있거나 키가 없으면 HTTP 클라이언트를 만들지 않는다. 켜져 있는데 키가 없을 때만 기동 시 WARN 한 줄을 남긴다. 키·Authorization 헤더·응답
 * 본문은 어디에도 찍지 않는다.
 */
@Slf4j
@Component
public class LangfuseExporter {

  /** 실패 로그의 이름 — 관측 도구가 이 문자열로 찾는다. */
  static final String FAILURE_EVENT = "langfuse.export.failed";

  static final String TRACES_PATH = "/api/public/otel/v1/traces";

  /** 기록 지우기 — 공개 API {@code DELETE /api/public/traces}, 본문 {@code {"traceIds":[…]}}. */
  static final String DELETE_TRACES_PATH = "/api/public/traces";

  static final String INGESTION_VERSION_HEADER = "x-langfuse-ingestion-version";
  static final String INGESTION_VERSION = "4";

  /** 리소스 {@code service.name}이자 계측 범위 이름. Langfuse에서는 메타의 {@code resourceAttributes}로 보인다. */
  static final String SERVICE_NAME = "yris-core-api";

  // Langfuse span 속성 — SDK v4 LangfuseOtelSpanAttributes와 같은 이름이다.
  static final String TRACE_NAME = "langfuse.trace.name";
  static final String USER_ID = "user.id";
  static final String OBSERVATION_TYPE = "langfuse.observation.type";
  static final String MODEL = "langfuse.observation.model.name";
  static final String INPUT = "langfuse.observation.input";
  static final String OUTPUT = "langfuse.observation.output";
  static final String USAGE_DETAILS = "langfuse.observation.usage_details";
  static final String LEVEL = "langfuse.observation.level";
  static final String STATUS_MESSAGE = "langfuse.observation.status_message";

  /** 이 접두 아래 첫 단계 키만 Langfuse에서 걸러 볼 수 있다 — 접두 없는 속성은 메타의 {@code attributes} 칸으로 묻힌다. */
  static final String METADATA_PREFIX = "langfuse.observation.metadata.";

  static final String GENERATION = "generation";

  private static final int SPAN_KIND_INTERNAL = 1;
  private static final int STATUS_CODE_ERROR = 2;

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final HexFormat HEX = HexFormat.of();

  /** 꺼져 있거나 키가 없으면 {@code null}이다 — 만들지 않은 클라이언트는 부를 수도 없다. */
  private final RestClient restClient;

  private final Executor executor;

  @Autowired
  public LangfuseExporter(
      LangfuseProperties properties, @Qualifier("langfuseExportExecutor") Executor executor) {
    this(
        properties,
        executor,
        () -> RestClient.builder().requestFactory(requestFactory(properties.timeout())));
  }

  /**
   * 테스트가 실행기와 HTTP 계층을 갈아 끼우는 자리.
   *
   * <p>빌더를 {@link Supplier}로 받는 것은 꺼진 설정에서 JDK HTTP 클라이언트(선택자 스레드를 하나 띄운다)를 아예 만들지 않기 위해서다.
   */
  LangfuseExporter(
      LangfuseProperties properties, Executor executor, Supplier<RestClient.Builder> builder) {
    this.executor = executor;
    if (!properties.enabled()) {
      this.restClient = null;
      return;
    }
    if (!properties.hasKeys()) {
      log.warn(
          "Langfuse 기록 꺼짐 — yris.observability.langfuse.enabled=true지만"
              + " LANGFUSE_PUBLIC_KEY·LANGFUSE_SECRET_KEY 중 빈 것이 있다. 기록 없이 돈다.");
      this.restClient = null;
      return;
    }
    this.restClient =
        builder
            .get()
            .baseUrl(properties.baseUrl())
            .defaultHeaders(
                headers -> {
                  headers.setBasicAuth(properties.publicKey(), properties.secretKey());
                  headers.set(INGESTION_VERSION_HEADER, INGESTION_VERSION);
                })
            .build();
    log.info("Langfuse 기록 켜짐 — baseUrl={}, timeout={}", properties.baseUrl(), properties.timeout());
  }

  /** 기록을 실제로 보내는 상태인가 — 켜져 있고 키가 둘 다 있을 때만 참이다. */
  public boolean active() {
    return restClient != null;
  }

  /**
   * 호출 하나를 트레이스 하나로 보낸다. 기다리지 않고 돌아가며 예외를 내지 않는다.
   *
   * <p>기록을 {@link Supplier}로 받는 것은 조립을 전송 스레드로 넘기기 위해서다 — 조립 비용도 요청 스레드에 남지 않고, 조립이 깨져도 요청으로 번지지
   * 않는다. 꺼져 있으면 부르지도 않는다.
   *
   * @param traceId 이 기록의 트레이스 ID — {@link #newTraceId()}로 뽑은 소문자 16진 32자리. 부르는 쪽이 장부에 적어 둔 값 그대로
   *     보낸다
   */
  public void export(String traceId, Supplier<LangfuseGeneration> generation) {
    if (restClient == null) {
      return;
    }
    try {
      executor.execute(() -> send(traceId, generation));
    } catch (RejectedExecutionException e) {
      warn("rejected");
    } catch (RuntimeException e) {
      warn("error");
    }
  }

  /**
   * 기록 여럿을 지운다 — {@code DELETE {base}/api/public/traces}, 본문 {@code {"traceIds":[…]}}. 기다렸다가 결과를
   * 돌려주며 예외를 내지 않는다. 제한 시간은 전송과 같다({@code yris.observability.langfuse.timeout}).
   *
   * <p>꺼져 있으면 보내지 않고 실패({@code inactive})를 돌려준다 — 부르는 쪽은 먼저 {@link #active()}를 본다. 없는 ID를 지워 달라고 해도
   * Langfuse는 2xx로 답한다.
   *
   * @param traceIds 지울 트레이스 ID — 한 번에 50개까지(Langfuse 공개 API 상한)
   * @return 2xx면 성공, 그 밖은 실패 원인 종류({@code http-NNN}·{@code timeout}·{@code network}·{@code error})
   */
  public TraceDeletion deleteTraces(List<String> traceIds) {
    if (restClient == null) {
      return TraceDeletion.failed("inactive");
    }
    try {
      restClient
          .method(HttpMethod.DELETE)
          .uri(DELETE_TRACES_PATH)
          .contentType(MediaType.APPLICATION_JSON)
          .body(JSON.writeValueAsBytes(new DeleteTracesRequest(List.copyOf(traceIds))))
          .retrieve()
          .toBodilessEntity();
      return TraceDeletion.SUCCEEDED;
    } catch (RestClientResponseException e) {
      // 오류 본문은 남기지 않는다 — 인증 실패 응답에 키 일부가 실려 올 수 있다.
      return TraceDeletion.failed("http-" + e.getStatusCode().value());
    } catch (ResourceAccessException e) {
      return TraceDeletion.failed(isTimeout(e) ? "timeout" : "network");
    } catch (RuntimeException e) {
      return TraceDeletion.failed("error");
    }
  }

  /**
   * 새 트레이스 ID — 16바이트 무작위의 소문자 16진 32자리. 전부 0인 ID는 OTLP에서 무효라 다시 뽑는다.
   *
   * <p>부르는 쪽이 보내기 전에 뽑는다({@link #export}) — 장부에 먼저 적을 수 있게.
   */
  public static String newTraceId() {
    return randomId(16);
  }

  /** 전송 스레드의 몫 — 조립·직렬화·전송. 무엇이 깨져도 원인 종류 WARN 한 줄로 끝난다. */
  private void send(String traceId, Supplier<LangfuseGeneration> generation) {
    byte[] body;
    try {
      body = JSON.writeValueAsBytes(requestOf(generation.get(), traceId, randomId(8)));
    } catch (RuntimeException e) {
      warn("build");
      return;
    }
    try {
      restClient
          .post()
          .uri(TRACES_PATH)
          .contentType(MediaType.APPLICATION_JSON)
          .body(body)
          .retrieve()
          .toBodilessEntity();
    } catch (RestClientResponseException e) {
      // 오류 본문은 남기지 않는다 — 인증 실패 응답에 키 일부가 실려 올 수 있다.
      warn("http-" + e.getStatusCode().value());
    } catch (ResourceAccessException e) {
      warn(isTimeout(e) ? "timeout" : "network");
    } catch (RuntimeException e) {
      warn("error");
    }
  }

  private static void warn(String cause) {
    log.warn("{} — 기록을 버린다. cause={}", FAILURE_EVENT, cause);
  }

  /**
   * OTLP 요청 하나 — 리소스 하나, 계측 범위 하나, span 하나.
   *
   * <p>span 하나에 트레이스 속성({@code langfuse.trace.name}·{@code user.id})과 관측 속성을 함께 단다. Langfuse v4는 관측
   * 단위로 거르므로 트레이스 속성이 관측마다 있어야 하는데, 여기선 관측이 하나뿐이라 그 하나에 달면 된다.
   */
  static ExportRequest requestOf(LangfuseGeneration generation, String traceId, String spanId) {
    OtlpSpan span =
        new OtlpSpan(
            traceId,
            spanId,
            generation.name(),
            SPAN_KIND_INTERNAL,
            unixNanos(generation.start()),
            unixNanos(generation.end()),
            attributesOf(generation),
            generation.level() == LangfuseGeneration.Level.ERROR
                ? new Status(STATUS_CODE_ERROR, generation.statusMessage())
                : null);
    return new ExportRequest(
        List.of(
            new ResourceSpans(
                new Resource(List.of(attribute("service.name", SERVICE_NAME))),
                List.of(new ScopeSpans(new Scope(SERVICE_NAME), List.of(span))))));
  }

  private static List<KeyValue> attributesOf(LangfuseGeneration generation) {
    List<KeyValue> attributes = new ArrayList<>();
    add(attributes, TRACE_NAME, generation.traceName());
    add(attributes, USER_ID, generation.userId());
    add(attributes, OBSERVATION_TYPE, GENERATION);
    add(attributes, MODEL, generation.model());
    add(attributes, INPUT, json(generation.input()));
    add(attributes, OUTPUT, json(generation.output()));
    add(attributes, USAGE_DETAILS, json(usageDetails(generation.usage())));
    add(attributes, LEVEL, generation.level() == null ? null : generation.level().name());
    add(attributes, STATUS_MESSAGE, generation.statusMessage());
    if (generation.metadata() != null) {
      generation
          .metadata()
          .forEach((key, value) -> add(attributes, METADATA_PREFIX + key, json(value)));
    }
    return attributes;
  }

  /** {@code null}은 싣지 않는다 — 빈 속성이 Langfuse에서 빈 문자열로 보이지 않게. */
  private static void add(List<KeyValue> attributes, String key, String value) {
    if (value != null) {
      attributes.add(attribute(key, value));
    }
  }

  private static KeyValue attribute(String key, String value) {
    return new KeyValue(key, new AnyValue(value));
  }

  /** SDK와 같은 규칙 — 문자열은 그대로, 그 밖은 JSON 문자열이다. */
  private static String json(Object value) {
    if (value == null || value instanceof String) {
      return (String) value;
    }
    return JSON.writeValueAsString(value);
  }

  private static Map<String, Long> usageDetails(LangfuseGeneration.Usage usage) {
    if (usage == null) {
      return null;
    }
    Map<String, Long> details = new LinkedHashMap<>();
    if (usage.input() != null) {
      details.put("input", usage.input());
    }
    if (usage.output() != null) {
      details.put("output", usage.output());
    }
    if (usage.total() != null) {
      details.put("total", usage.total());
    }
    return details.isEmpty() ? null : details;
  }

  /** OTLP JSON은 64비트 정수를 문자열로 싣는다. */
  private static String unixNanos(Instant instant) {
    return Long.toString(instant.getEpochSecond() * 1_000_000_000L + instant.getNano());
  }

  /** 트레이스 ID 16바이트·span ID 8바이트, 소문자 16진. 전부 0인 ID는 OTLP에서 무효라 다시 뽑는다. */
  private static String randomId(int bytes) {
    byte[] id = new byte[bytes];
    byte[] zero = new byte[bytes];
    do {
      ThreadLocalRandom.current().nextBytes(id);
    } while (Arrays.equals(id, zero));
    return HEX.formatHex(id);
  }

  /** 연결·응답 제한 시간 초과 — JDK 클라이언트는 {@link HttpTimeoutException}을, 그 밖의 경로는 소켓 시간 초과를 원인으로 단다. */
  private static boolean isTimeout(Throwable e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
        return true;
      }
    }
    return false;
  }

  /** 제한 시간을 건 요청 팩토리 — 기본값은 무한 대기라 Langfuse가 멈추면 전송 스레드가 통째로 멈춘다. */
  static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
    HttpClient httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(timeout);
    return factory;
  }

  /**
   * 기록 지우기의 결과.
   *
   * @param succeeded 2xx를 받았는가
   * @param cause 실패 원인 종류({@code http-NNN}·{@code timeout}·{@code network}·{@code error}·{@code
   *     inactive}) — 성공이면 {@code null}
   */
  public record TraceDeletion(boolean succeeded, String cause) {

    static final TraceDeletion SUCCEEDED = new TraceDeletion(true, null);

    static TraceDeletion failed(String cause) {
      return new TraceDeletion(false, cause);
    }
  }

  /** 기록 지우기 본문 — Langfuse 공개 API 모양 그대로다. */
  record DeleteTracesRequest(List<String> traceIds) {}

  // ── OTLP/HTTP JSON 본문 — opentelemetry-proto의 JSON 표기 그대로다(ID는 16진, 시각은 문자열). ──

  record ExportRequest(List<ResourceSpans> resourceSpans) {}

  record ResourceSpans(Resource resource, List<ScopeSpans> scopeSpans) {}

  record Resource(List<KeyValue> attributes) {}

  record ScopeSpans(Scope scope, List<OtlpSpan> spans) {}

  record Scope(String name) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record OtlpSpan(
      String traceId,
      String spanId,
      String name,
      int kind,
      String startTimeUnixNano,
      String endTimeUnixNano,
      List<KeyValue> attributes,
      Status status) {}

  record KeyValue(String key, AnyValue value) {}

  record AnyValue(String stringValue) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Status(int code, String message) {}
}
