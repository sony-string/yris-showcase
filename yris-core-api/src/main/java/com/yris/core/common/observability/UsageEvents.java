package com.yris.core.common.observability;

import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import com.yris.core.common.web.VisitorIdFilter;
import com.yris.core.common.web.VisitorIdSource;
import com.yris.core.common.web.YrisHeaders;
import jakarta.servlet.http.HttpServletRequest;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 이용 사건 기록기 — 사건 하나를 로거 {@value #LOGGER_NAME}의 INFO 한 줄로 남긴다.
 *
 * <p>로그 수집 경로가 이 로거 이름으로 사건 줄만 골라 13개월 보관소로 보낸다. 그래서 운영 로그는 이 이름을 쓰지 않고, 사건 줄에는 회원
 * 번호·IP·User-Agent·검색어 원문·글을 싣지 않는다. 칸은 구조화 로그 설정이 맨 위 JSON 필드로 내보낸다.
 *
 * <p>공통 칸(방문자 번호·그 출처·로그인 여부·웹/확장 구분)은 지금 처리 중인 요청에서 읽는다. 도메인 코드는 사건별 값만 넘긴다 — 이 클래스는 common이라 도메인
 * 타입을 받을 수 없다.
 *
 * <ul>
 *   <li>방문자 번호: {@code /v1} 요청은 {@link VisitorIdFilter}가 정한 번호와 출처, 그 밖({@code /auth})은 유효한 번호
 *       헤더(출처 {@code header}). 기록 거부 표시({@code Sec-GPC: 1}·{@code X-Yris-No-Track: 1})가 있으면 번호를 싣지
 *       않고 출처를 {@code opted_out}로 둔다 — 단 서버가 새로 만든 번호는 {@code new} 그대로다(봇 거르기가 출처를 본다).
 *   <li>웹/확장 구분: {@code Origin}이 {@code chrome-extension://}로 시작하면 확장, CORS 허용 목록의 웹 출처와 정확히 같으면 웹,
 *       {@code Origin}이 없고 {@code Sec-Fetch-Site: none}이면 확장(크롬은 확장의 GET에 {@code Origin}을 싣지 않는다),
 *       그 밖은 null.
 * </ul>
 *
 * <p>정적 유틸인 것은 기존 웹 슬라이스 테스트가 새 빈 배선에 묶이지 않게 하기 위해서다. 켜기 설정과 웹 출처 목록은 {@code WebMvcConfig}가 기동 때 한
 * 번 {@link #configure} 한다. 그 전과 꺼짐이면 아무것도 남기지 않는다.
 *
 * <p>기록 실패는 요청으로 번지지 않는다 — 삼키고 경고 한 줄만 남긴다.
 */
@Slf4j
public final class UsageEvents {

  /** 사건 줄의 로거 이름 — 로그 수집 경로가 이 이름으로 고른다. 바꾸면 수집 쪽 선택자도 함께 바꾼다. */
  public static final String LOGGER_NAME = "yris.event";

  static final String GPC_HEADER = "Sec-GPC";
  static final String OPTED_OUT = "opted_out";
  static final String EXTENSION_SCHEME = "chrome-extension://";
  static final String SEC_FETCH_SITE_HEADER = "Sec-Fetch-Site";

  /** 실제 출력 — 시험이 실패하는 출력으로 바꿔 끼운다. */
  private static final Output LOG_OUTPUT = new LoggerOutput(LoggerFactory.getLogger(LOGGER_NAME));

  private static volatile boolean enabled;
  private static volatile Set<String> webOrigins = Set.of();
  private static volatile Output output = LOG_OUTPUT;

  private UsageEvents() {}

  /**
   * 켜기 설정과 웹 출처 목록을 정한다.
   *
   * @param allowedOrigins CORS 허용 목록 — {@code http://}·{@code https://}로 시작하고 {@code *}가 없는 항목만 웹
   *     출처로 쓴다
   */
  public static void configure(boolean enabled, String[] allowedOrigins) {
    webOrigins =
        allowedOrigins == null
            ? Set.of()
            : Arrays.stream(allowedOrigins)
                .filter(origin -> origin != null && !origin.contains("*"))
                .filter(origin -> origin.startsWith("http://") || origin.startsWith("https://"))
                .collect(Collectors.toUnmodifiableSet());
    UsageEvents.enabled = enabled;
  }

  /** 사건 한 건을 남긴다. 꺼져 있으면 바로 돌아간다. */
  public static void record(UsageEvent event) {
    if (!enabled || event == null) {
      return;
    }
    try {
      RequestFacts facts = RequestFacts.current(webOrigins);
      boolean loggedIn = event.loggedIn() != null ? event.loggedIn() : facts.authenticated();

      List<Map.Entry<String, Object>> fields = new ArrayList<>();
      fields.add(entry("event_id", UUID.randomUUID().toString()));
      fields.add(entry("action", event.type().action()));
      fields.add(entry("category", event.type().category()));
      fields.add(entry("visitor_id", facts.visitorId()));
      fields.add(entry("visitor_source", facts.visitorSource()));
      fields.add(entry("logged_in", loggedIn));
      fields.add(entry("client", facts.client()));
      event.fields().forEach((name, value) -> fields.add(entry(name, value)));

      output.write(event.type().message(), fields);
    } catch (RuntimeException e) {
      log.warn("이용 사건 기록 실패 — type={}, error={}", event.type(), e.getClass().getName());
    }
  }

  /** 시험용 — {@code null}이면 실제 출력으로 되돌린다. */
  static void output(Output replacement) {
    output = replacement == null ? LOG_OUTPUT : replacement;
  }

  private static Map.Entry<String, Object> entry(String name, Object value) {
    return new SimpleImmutableEntry<>(name, value);
  }

  /** 사건 줄을 내보내는 곳. */
  @FunctionalInterface
  interface Output {
    void write(String message, List<Map.Entry<String, Object>> fields);
  }

  private record LoggerOutput(Logger logger) implements Output {

    @Override
    public void write(String message, List<Map.Entry<String, Object>> fields) {
      LoggingEventBuilder line = logger.atInfo();
      for (Map.Entry<String, Object> field : fields) {
        line = line.addKeyValue(field.getKey(), field.getValue());
      }
      line.log(message);
    }
  }

  /** 지금 요청에서 읽은 공통 칸 재료. 요청 밖(별도 스레드 등)이면 전부 비어 있다. */
  private record RequestFacts(
      String visitorId, String visitorSource, String client, boolean authenticated) {

    private static final RequestFacts NONE = new RequestFacts(null, null, null, false);

    static RequestFacts current(Set<String> webOrigins) {
      RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
      if (!(attributes instanceof ServletRequestAttributes servlet)) {
        return NONE;
      }
      HttpServletRequest request = servlet.getRequest();

      String visitorId;
      String source;
      if (request.getAttribute(YrisHeaders.VISITOR_ID_ATTRIBUTE) instanceof UUID filtered) {
        visitorId = filtered.toString();
        source =
            request.getAttribute(YrisHeaders.VISITOR_SOURCE_ATTRIBUTE)
                    instanceof VisitorIdSource decided
                ? decided.code()
                : null;
      } else {
        Optional<UUID> header = VisitorIdFilter.parse(request.getHeader(YrisHeaders.VISITOR_ID));
        visitorId = header.map(UUID::toString).orElse(null);
        source = header.isPresent() ? VisitorIdSource.HEADER.code() : null;
      }

      if (optedOut(request)) {
        visitorId = null;
        if (!VisitorIdSource.NEW.code().equals(source)) {
          source = OPTED_OUT;
        }
      }

      return new RequestFacts(
          visitorId,
          source,
          client(
              request.getHeader(HttpHeaders.ORIGIN),
              request.getHeader(SEC_FETCH_SITE_HEADER),
              webOrigins),
          request.getAttribute(AccessTokenAuthenticationFilter.AUTHENTICATED_USER_ID) != null);
    }

    private static boolean optedOut(HttpServletRequest request) {
      return "1".equals(request.getHeader(GPC_HEADER))
          || "1".equals(request.getHeader(YrisHeaders.NO_TRACK));
    }

    private static String client(String origin, String secFetchSite, Set<String> webOrigins) {
      if (origin == null) {
        return "none".equals(secFetchSite) ? "extension" : null;
      }
      if (origin.startsWith(EXTENSION_SCHEME)) {
        return "extension";
      }
      return webOrigins.contains(origin) ? "web" : null;
    }
  }
}
