package com.yris.core.common.ratelimit;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 호출자 IP — 프록시가 붙인 헤더를 <b>오른쪽부터</b> 읽는다.
 *
 * <p>왼쪽부터 읽으면 클라이언트가 직접 넣은 값이 키가 되어 한도를 무한히 우회할 수 있다. 오른쪽 끝은 우리 인프라(로드밸런서)가 붙인 값이므로, 거기서부터 사설·루프백
 * 주소를 건너뛰며 처음 만나는 공인 주소가 실제 호출자다.
 *
 * <p>헤더 줄이 여럿이면 보낸 순서대로 모두 이어서 읽는다. 첫 줄만 읽으면 클라이언트가 직접 넣은 줄이 키가 될 수 있다 — 우리 인프라가 붙인 값은 뒤쪽에 있다.
 *
 * <p>헤더가 없으면 소켓의 직전 주소를 쓴다 — 로컬 개발과 헤더를 붙이지 않는 경로가 그 경우다.
 */
@Component
public class IpKeyResolver implements RateLimitKeyResolver {

  /** 프록시가 붙이는 표준 헤더 — Spring 의 {@code HttpHeaders} 상수 목록에는 없는 이름이라 직접 둔다. */
  private static final String FORWARDED_FOR = "X-Forwarded-For";

  /** IPv4·IPv6 문자열만 파싱한다 — 호스트명 모양이 오면 이름 해석(DNS)을 타므로 애초에 거른다. */
  private static final Pattern IP_LITERAL = Pattern.compile("^[0-9a-fA-F.:]+$");

  /** IPv6 유니크 로컬(fc00::/7) — {@code isSiteLocalAddress}가 덮지 않는 대역이다. */
  private static final int IPV6_UNIQUE_LOCAL_PREFIX = 0xFC;

  @Override
  public String key() {
    return "ip";
  }

  @Override
  public Optional<String> resolve(HttpServletRequest request) {
    String forwarded = String.join(",", Collections.list(request.getHeaders(FORWARDED_FOR)));
    if (!forwarded.isBlank()) {
      String[] hops = forwarded.split(",");
      for (int i = hops.length - 1; i >= 0; i--) {
        String candidate = hops[i].trim();
        if (isPublicAddress(candidate)) {
          return Optional.of(candidate);
        }
      }
    }
    return Optional.ofNullable(request.getRemoteAddr());
  }

  private boolean isPublicAddress(String candidate) {
    if (candidate.isEmpty() || !IP_LITERAL.matcher(candidate).matches()) {
      return false;
    }
    try {
      InetAddress address = InetAddress.getByName(candidate);
      byte[] octets = address.getAddress();
      boolean uniqueLocalIpv6 =
          octets.length == 16 && (octets[0] & 0xFE) == IPV6_UNIQUE_LOCAL_PREFIX;
      return !address.isSiteLocalAddress()
          && !address.isLoopbackAddress()
          && !address.isLinkLocalAddress()
          && !address.isAnyLocalAddress()
          && !uniqueLocalIpv6;
    } catch (UnknownHostException e) {
      return false;
    }
  }
}
