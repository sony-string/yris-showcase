package com.yris.core.common.config;

import com.yris.core.common.security.AuthCookies;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 로그의 민감 값 가림 — {@code Bearer} 뒤 값과 JWT 모양은 {@code [token]}, 민감 키의 값과 Slack 웹훅 주소의 비밀 경로는 {@code
 * [masked]}. 민감 키는 대소문자를 가리지 않고, 키-값 필드뿐 아니라 글 안의 {@code 키=값}·{@code 키: 값}·{@code "키":"값"} 꼴에서도
 * 가린다.
 *
 * <p>모든 로거에 건다 — 이 앱의 로그 문장은 토큰·쿠키를 싣지 않지만, 프레임워크 예외 문자열이 요청 헤더·쿠키를 통째로 싣는 경우까지 문장마다의 조심에 맡기지 않는다.
 */
final class LogMasker {

  /** 인증 헤더·쿠키 헤더와 이 앱이 내려 주는 인증 쿠키 이름, 토큰을 담는 키 — 대소문자를 가리지 않는다. */
  private static final Set<String> SENSITIVE_KEYS = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

  static {
    SENSITIVE_KEYS.addAll(
        Set.of(
            "Authorization",
            "Cookie",
            "Set-Cookie",
            AuthCookies.REFRESH_TOKEN,
            AuthCookies.TICKET,
            AuthCookies.OAUTH_STATE,
            AuthCookies.GUEST,
            "accessToken",
            "refreshToken"));
  }

  static final String TOKEN = "[token]";
  static final String MASKED = "[masked]";

  /** {@code Bearer} 뒤 값 — 닫는 따옴표·쉼표·괄호는 값이 아니라 남긴다. */
  private static final Pattern BEARER = Pattern.compile("(?i)(Bearer\\s+)[^\\s\",;\\]}]+");

  /** 세 조각 JWT와 다섯 조각 JWE(가입·재동의 티켓) — JWE의 둘째 조각은 비어 있을 수 있다. */
  private static final Pattern JWT =
      Pattern.compile(
          "\\beyJ[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]*"
              + "(?:\\.[A-Za-z0-9_-]*\\.[A-Za-z0-9_-]+)?");

  /** Slack Incoming Webhook 주소 — 경로 자체가 발송 권한이다. 발송 실패 예외 문구가 요청 주소를 그대로 싣는다. */
  private static final Pattern SLACK_WEBHOOK =
      Pattern.compile("(https?://hooks\\.slack\\.com/services/)[A-Za-z0-9_/-]+");

  private static final String KEYS =
      SENSITIVE_KEYS.stream().map(Pattern::quote).reduce((a, b) -> a + "|" + b).orElseThrow();

  /**
   * 맵을 통째로 찍은 꼴({@code {Cookie=…, Authorization=…}}) — 값은 다음 {@code , 키=}나 {@code }} 앞까지다. 값에
   * 빈칸·쉼표가 들어가도 끝까지 가린다.
   */
  private static final Pattern DUMPED_PAIR =
      Pattern.compile("([{,]\\s?)(" + KEYS + ")=(.*?)(?=, [\\w.-]+=|})", Pattern.CASE_INSENSITIVE);

  /** JSON 꼴({@code "키":"값"}) — 값은 닫는 따옴표 앞까지다. */
  private static final Pattern QUOTED_PAIR =
      Pattern.compile(
          "(\"(?:" + KEYS + ")\"\\s*:\\s*\")((?:[^\"\\\\]|\\\\.)*)\"", Pattern.CASE_INSENSITIVE);

  /** 헤더 꼴({@code 키: 값}) — 값은 줄·쉼표·쌍반점·닫는 괄호 앞까지다. */
  private static final Pattern HEADER_PAIR =
      Pattern.compile("(?<![\\w-])(" + KEYS + "):[ \\t]*([^,;}\\r\\n]+)", Pattern.CASE_INSENSITIVE);

  /** 글 안의 {@code 키=값} — 값은 빈칸 앞까지다. */
  private static final Pattern INLINE_PAIR =
      Pattern.compile("(?<![\\w-])(" + KEYS + ")=([^\\s,;}]+)", Pattern.CASE_INSENSITIVE);

  /** 이미 가린 값 — 가림 자리표시와 {@code Bearer}만으로 된 값은 따옴표에 싸여 있어도 그대로 둔다. */
  private static final Pattern ALREADY_MASKED =
      Pattern.compile(
          "\"?(?:\\[(?:token|masked)]|Bearer)(?:\\s+(?:\\[(?:token|masked)]|Bearer))*\"?",
          Pattern.CASE_INSENSITIVE);

  private LogMasker() {}

  /**
   * @return 키-값에서 민감 키는 {@code [masked]}, 글 값은 토큰을 가린 값
   */
  static Object pair(String key, Object value) {
    if (key != null && SENSITIVE_KEYS.contains(key)) {
      return MASKED;
    }
    return value instanceof CharSequence text ? mask(text.toString()) : value;
  }

  static String mask(String text) {
    if (text == null || text.isEmpty()) {
      return text;
    }
    String masked = SLACK_WEBHOOK.matcher(text).replaceAll("$1" + MASKED);
    masked = BEARER.matcher(masked).replaceAll("$1" + TOKEN);
    masked = JWT.matcher(masked).replaceAll(TOKEN);
    masked = maskValues(DUMPED_PAIR, masked, 3);
    masked = maskValues(QUOTED_PAIR, masked, 2);
    masked = maskValues(HEADER_PAIR, masked, 2);
    return maskValues(INLINE_PAIR, masked, 2);
  }

  /** 민감 키 뒤 값 자리만 {@code [masked]}로 바꾼다 — 이미 가린 값은 둔다. */
  private static String maskValues(Pattern pattern, String text, int valueGroup) {
    return pattern
        .matcher(text)
        .replaceAll(
            match -> {
              String whole = match.group();
              if (ALREADY_MASKED.matcher(match.group(valueGroup).strip()).matches()) {
                return Matcher.quoteReplacement(whole);
              }
              int start = match.start(valueGroup) - match.start();
              int end = match.end(valueGroup) - match.start();
              return Matcher.quoteReplacement(
                  whole.substring(0, start) + MASKED + whole.substring(end));
            });
  }
}
