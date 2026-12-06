package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.usage.NoTrack;
import com.yris.cowatch.common.usage.UsageClients;
import java.net.InetSocketAddress;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

/**
 * 핸드셰이크에서 {@code clientIp}·{@code userAgent}를 세션 속성에 넣는다 — IP는 핸드셰이크에만 있어 여기서 넘겨야 채팅 로그 요건이 채워진다.
 * 읽기는 {@link ConnectionInfo}.
 *
 * <p>이용 사건 기록용으로 {@code Sec-GPC} 거부 신호와 {@code Origin}으로 판정한 출처도 넣는다. 브라우저는 핸드셰이크에 임의 헤더를 실을 수 없어
 * 방문자 번호·{@code X-Yris-No-Track}은 CONNECT 프레임에서 받는다.
 */
@Component
public class HandshakeInfoInterceptor implements HandshakeInterceptor {

  /** 남기는 {@code User-Agent} 길이 상한 — REST의 비회원 기록({@code GuestRequester})도 같은 길이로 자른다. */
  public static final int USER_AGENT_MAX = 256;

  private final UsageClients usageClients;

  /**
   * @param allowedOrigins 방 REST의 CORS 허용 목록 — 그중 웹 주소를 출처 {@code web}으로 본다
   */
  public HandshakeInfoInterceptor(@Value("${yris.cors.allowed-origins}") String[] allowedOrigins) {
    this.usageClients = UsageClients.of(allowedOrigins);
  }

  @Override
  public boolean beforeHandshake(
      ServerHttpRequest request,
      ServerHttpResponse response,
      WebSocketHandler wsHandler,
      Map<String, Object> attributes) {
    InetSocketAddress remote = request.getRemoteAddress();
    String remoteAddress =
        remote == null || remote.getAddress() == null ? null : remote.getAddress().getHostAddress();
    String clientIp = ClientIps.resolve(request.getHeaders().get("X-Forwarded-For"), remoteAddress);
    if (clientIp != null) {
      attributes.put(ConnectionInfo.CLIENT_IP, clientIp);
    }
    String userAgent = request.getHeaders().getFirst(HttpHeaders.USER_AGENT);
    if (userAgent != null) {
      attributes.put(
          ConnectionInfo.USER_AGENT,
          userAgent.length() > USER_AGENT_MAX ? userAgent.substring(0, USER_AGENT_MAX) : userAgent);
    }
    if (NoTrack.signals(request.getHeaders().getFirst(NoTrack.GPC_HEADER))) {
      attributes.put(ConnectionInfo.OPTED_OUT, true);
    }
    String client =
        usageClients.classify(
            request.getHeaders().getFirst(HttpHeaders.ORIGIN),
            request.getHeaders().getFirst(UsageClients.SEC_FETCH_SITE_HEADER));
    if (client != null) {
      attributes.put(ConnectionInfo.USAGE_CLIENT, client);
    }
    return true;
  }

  @Override
  public void afterHandshake(
      ServerHttpRequest request,
      ServerHttpResponse response,
      WebSocketHandler wsHandler,
      Exception exception) {
    // 넣을 것은 핸드셰이크 전에 다 넣었다.
  }
}
