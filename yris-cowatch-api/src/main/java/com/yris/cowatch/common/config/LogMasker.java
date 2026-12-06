package com.yris.cowatch.common.config;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A 소유 로그의 민감 값 가림 — IP 리터럴은 {@code [ip]}, {@code Bearer} 뒤 값과 JWT 모양은 {@code [token]}, 민감 키의 값과
 * 브로커 접속 URI의 계정·호스트는 {@code [masked]}. 민감 키는 키-값 필드뿐 아니라 글 안의 {@code 키=값}·{@code 키: 값} 꼴에서도 가린다.
 *
 * <p>A 소유 로거(공통·방·접속 상태 패키지와 A가 설정한 스프링 메시징·웹소켓·AMQP·RabbitMQ 클라이언트 로거)에만 건다 — 스프링 메시징 예외 문자열은
 * 헤더·세션 속성을 통째로 싣고, 스프링 AMQP는 연결·채널을 찍을 때 브로커 접속 URI(계정·호스트)를 싣는다. 채팅·동기화 로그는 각 도메인이 가린다.
 */
final class LogMasker {

  private static final Set<String> OWNED_PREFIXES =
      Set.of(
          "com.yris.cowatch.common",
          "com.yris.cowatch.room",
          "com.yris.cowatch.presence",
          "org.springframework.messaging",
          "org.springframework.web.socket",
          "org.springframework.amqp",
          "com.rabbitmq.client");

  private static final Set<String> SENSITIVE_KEYS =
      Set.of(
          "clientIp",
          "userAgent",
          "x-client",
          "xClient",
          "Authorization",
          "joinCode",
          "joinCodeHash",
          "visitorId");

  static final String IP = "[ip]";
  static final String TOKEN = "[token]";
  static final String MASKED = "[masked]";

  private static final Pattern BEARER = Pattern.compile("(?i)(Bearer\\s+)\\S+");
  private static final Pattern JWT =
      Pattern.compile("\\beyJ[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*");

  /**
   * 브로커 접속 URI — 계정·호스트·포트를 가린다({@code amqps://[masked]/vhost}). 스프링 AMQP가 연결·채널을 글로 찍을 때 싣는다(연결
   * 만들기 INFO, 소비자 다시 시작 WARN).
   */
  private static final Pattern AMQP_URI = Pattern.compile("(?i)(amqps?://)[^\\s/,)\\]]+");

  /** 스프링 AMQP 연결 시도 글의 브로커 주소 목록({@code Attempting to connect to: [host:port]}). */
  private static final Pattern AMQP_ADDRESSES = Pattern.compile("(connect to: \\[)[^\\]]*(])");

  private static final Pattern IPV4 =
      Pattern.compile("(?<![\\w.])(?:\\d{1,3}\\.){3}\\d{1,3}(?![\\w.])");
  private static final Pattern IPV6_FULL =
      Pattern.compile("(?<![\\w:])(?:[0-9A-Fa-f]{1,4}:){7}[0-9A-Fa-f]{1,4}(?![\\w:])");

  /** {@code ::}를 품은 IPv6 — {@code 12:00:03} 같은 시각은 {@code ::}도 그룹 8개도 아니라 걸리지 않는다. */
  private static final Pattern IPV6_COMPRESSED =
      Pattern.compile(
          "(?<![\\w:])(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?"
              + "::(?:[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{1,4})*)?(?![\\w:])");

  private static final String KEYS =
      SENSITIVE_KEYS.stream().map(Pattern::quote).reduce((a, b) -> a + "|" + b).orElseThrow();

  /**
   * 맵을 통째로 찍은 꼴({@code {xClient=…, userAgent=…}}) — 값은 다음 {@code , 키=}나 {@code }} 앞까지다. 사용자 에이전트처럼
   * 값에 빈칸·쉼표가 들어가도 끝까지 가린다.
   */
  private static final Pattern DUMPED_PAIR =
      Pattern.compile("([{,]\\s?)(" + KEYS + ")=(.*?)(?=, [\\w.-]+=|})");

  /** 헤더 꼴({@code 키: 값}) — 값은 줄·쉼표·쌍반점·닫는 괄호 앞까지다. */
  private static final Pattern HEADER_PAIR =
      Pattern.compile("(?<![\\w-])(" + KEYS + "):[ \\t]*([^,;}\\r\\n]+)");

  /** 글 안의 {@code 키=값} — 값은 빈칸 앞까지다. */
  private static final Pattern INLINE_PAIR =
      Pattern.compile("(?<![\\w-])(" + KEYS + ")=([^\\s,;}]+)");

  /** 이미 가린 값 — 가림 자리표시와 {@code Bearer}만으로 된 값은 그대로 둔다. */
  private static final Pattern ALREADY_MASKED =
      Pattern.compile(
          "(?:\\[(?:ip|token|masked)]|Bearer)(?:\\s+(?:\\[(?:ip|token|masked)]|Bearer))*");

  private LogMasker() {}

  /**
   * @return A 소유 로거인지
   */
  static boolean owned(String loggerName) {
    if (loggerName == null) {
      return false;
    }
    for (String prefix : OWNED_PREFIXES) {
      if (loggerName.equals(prefix) || loggerName.startsWith(prefix + ".")) {
        return true;
      }
    }
    return false;
  }

  /** RabbitMQ 클라이언트가 연결 수신 스레드에 붙이는 이름의 앞부분 — 뒤에 브로커 주소({@code 호스트:포트})가 온다. */
  private static final String AMQP_CONNECTION_THREAD = "AMQP Connection ";

  /**
   * @return 로그에 싣는 스레드 이름 — RabbitMQ 연결 수신 스레드면 브로커 주소를 가린다. 그 스레드에서 찍는 로그는 로거와 상관없이 가린다
   */
  static String threadName(String name) {
    return name != null && name.startsWith(AMQP_CONNECTION_THREAD)
        ? AMQP_CONNECTION_THREAD + MASKED
        : name;
  }

  /**
   * @return 그 로거의 글에서 IP·토큰을 가린 값(A 소유가 아니면 원문)
   */
  static String text(String loggerName, String text) {
    return owned(loggerName) ? mask(text) : text;
  }

  /**
   * @return 그 로거의 키-값에서 민감 키는 {@code [masked]}, 글 값은 IP·토큰을 가린 값(A 소유가 아니면 원값)
   */
  static Object pair(String loggerName, String key, Object value) {
    if (!owned(loggerName)) {
      return value;
    }
    if (SENSITIVE_KEYS.contains(key)) {
      return MASKED;
    }
    return value instanceof CharSequence text ? mask(text.toString()) : value;
  }

  static String mask(String text) {
    if (text == null || text.isEmpty()) {
      return text;
    }
    String masked = BEARER.matcher(text).replaceAll("$1" + TOKEN);
    masked = AMQP_URI.matcher(masked).replaceAll("$1" + MASKED);
    masked = AMQP_ADDRESSES.matcher(masked).replaceAll("$1" + MASKED + "$2");
    masked = JWT.matcher(masked).replaceAll(TOKEN);
    masked = IPV4.matcher(masked).replaceAll(IP);
    masked = IPV6_FULL.matcher(masked).replaceAll(IP);
    masked = IPV6_COMPRESSED.matcher(masked).replaceAll(IP);
    masked = maskValues(DUMPED_PAIR, masked, 3, "=");
    masked = maskValues(HEADER_PAIR, masked, 2, ": ");
    return maskValues(INLINE_PAIR, masked, 2, "=");
  }

  /** 민감 키 뒤 값을 {@code [masked]}로 바꾼다 — 이미 가린 값은 둔다. */
  private static String maskValues(Pattern pattern, String text, int valueGroup, String separator) {
    return pattern
        .matcher(text)
        .replaceAll(
            match -> {
              String value = match.group(valueGroup).strip();
              if (ALREADY_MASKED.matcher(value).matches()) {
                return Matcher.quoteReplacement(match.group());
              }
              String prefix = valueGroup == 3 ? match.group(1) + match.group(2) : match.group(1);
              return Matcher.quoteReplacement(prefix + separator + MASKED);
            });
  }
}
