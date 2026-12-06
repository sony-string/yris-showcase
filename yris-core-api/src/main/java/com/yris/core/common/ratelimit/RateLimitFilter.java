package com.yris.core.common.ratelimit;

import com.yris.core.common.exception.RateLimitedException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * 등록된 규칙에 걸리는 요청만 한도를 건다.
 *
 * <p>필터는 전 경로에 붙이고 대상 판정은 안에서 한다 — 규칙이 늘 때 등록 코드를 고치지 않게 하려는 것이고, 규칙이 설정에 있다는 사실과도 맞는다.
 *
 * <p>막을 때는 컨트롤러에 넘기지 않는다. 그래서 응답 본문을 이 필터가 직접 쓴다 — 예외 어드바이스는 서블릿 디스패치 뒤에야 도는데 여기서 이미 끊기기 때문이다.
 *
 * <p>규칙이 {@code silent} 면 막은 응답이 <b>통과한 응답과 같다</b>. 그 경로의 성공 응답이 본문 없는 200 이라는 사실에 기대고 있으므로, 그쪽에
 * 본문이 생기면 여기도 함께 고쳐야 한다.
 */
@Slf4j
public class RateLimitFilter extends OncePerRequestFilter {

  /** 버킷 키 — 코드가 세는 규칙({@link NamedRateLimiter})도 같은 꼴을 쓴다. */
  static final String BUCKET_KEY_FORMAT = "rl:%s:%s";

  private final List<CompiledRule> rules;
  private final Map<String, RateLimitKeyResolver> keyResolvers;
  private final RedisTokenBucket tokenBucket;

  public RateLimitFilter(
      RateLimitProperties properties,
      List<RateLimitKeyResolver> keyResolvers,
      RedisTokenBucket tokenBucket) {
    PathPatternParser parser = PathPatternParser.defaultInstance;
    this.rules =
        properties.rules().stream()
            .filter(rule -> rule.path() != null)
            .map(rule -> new CompiledRule(rule, parser.parse(rule.path())))
            .toList();
    this.keyResolvers =
        keyResolvers.stream()
            .collect(
                Collectors.toMap(
                    RateLimitKeyResolver::key,
                    Function.identity(),
                    (a, b) -> a,
                    LinkedHashMap::new));
    this.tokenBucket = tokenBucket;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    Optional<CompiledRule> matched = match(request);
    if (matched.isEmpty()) {
      filterChain.doFilter(request, response);
      return;
    }

    RateLimitProperties.Rule rule = matched.get().rule();
    Optional<String> keyValue = resolveKey(rule, request);
    if (keyValue.isEmpty()) {
      filterChain.doFilter(request, response);
      return;
    }

    RedisTokenBucket.Consumption consumption =
        tokenBucket.consume(BUCKET_KEY_FORMAT.formatted(rule.name(), keyValue.get()), rule);
    if (consumption.allowed()) {
      filterChain.doFilter(request, response);
      return;
    }

    if (rule.silent()) {
      // 막혔다는 사실을 응답에 남기지 않는다 — 상태도 헤더도 본문도 통과했을 때와 같다.
      // 막은 사실은 로그에만 남는다.
      log.warn(
          "ratelimit.blocked.silent — rule={}, retryAfter={}s",
          rule.name(),
          consumption.retryAfterSeconds());
      response.setStatus(200);
      return;
    }

    response.setStatus(429);
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding("UTF-8");
    response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(consumption.retryAfterSeconds()));
    response.getWriter().write(RateLimitedException.PROBLEM_BODY);
  }

  private Optional<CompiledRule> match(HttpServletRequest request) {
    PathContainer path = PathContainer.parsePath(request.getRequestURI());
    return rules.stream()
        .filter(candidate -> candidate.rule().appliesTo(request.getMethod()))
        .filter(candidate -> candidate.pattern().matches(path))
        .findFirst();
  }

  private Optional<String> resolveKey(RateLimitProperties.Rule rule, HttpServletRequest request) {
    RateLimitKeyResolver resolver = keyResolvers.get(rule.key());
    if (resolver == null) {
      log.warn("키 해석기가 없는 규칙이라 건너뛴다 — rule={}, key={}", rule.name(), rule.key());
      return Optional.empty();
    }
    return resolver.resolve(request);
  }

  /** 설정 규칙 + 미리 파싱한 경로 패턴 — 요청마다 패턴을 다시 만들지 않는다. */
  private record CompiledRule(RateLimitProperties.Rule rule, PathPattern pattern) {}
}
