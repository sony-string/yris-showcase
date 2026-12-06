package com.yris.cowatch.common.realtime;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 태스크 연결 상한 — 열린 소켓(CONNECT 전 포함)이 상한 이상이면 {@code /ws}·{@code /v1/tier-ws} 업그레이드를 503(본문 없음)으로
 * 거부한다.
 *
 * <p>판정과 수립 사이 경합으로 동시 요청 수만큼 넘칠 수 있다(수용). 인증 전 소켓도 상한을 차지하므로 CONNECT 대기 검사가 짝이다.
 */
public class ConnectionLimitFilter extends OncePerRequestFilter {

  /** 핸드셰이크 경로 — 방 세션·티어표 세션. */
  public static final Set<String> PATHS =
      Set.of(WebSocketConfig.ROOM_PATH, WebSocketConfig.TIER_PATH);

  private final SocketTable sockets;
  private final RealtimeMetrics metrics;
  private final int maxConnections;

  public ConnectionLimitFilter(SocketTable sockets, RealtimeMetrics metrics, int maxConnections) {
    this.sockets = sockets;
    this.metrics = metrics;
    this.maxConnections = maxConnections;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !"GET".equals(request.getMethod()) || !PATHS.contains(request.getRequestURI());
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (sockets.openCount() >= maxConnections) {
      metrics.upgradeRejected();
      response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
      response.setContentLength(0);
      return;
    }
    chain.doFilter(request, response);
  }
}
