package com.yris.cowatch.common.realtime;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 호출자 IP — {@code X-Forwarded-For}를 <b>오른쪽부터</b> 읽어 처음 만나는 공인 주소 리터럴(core와 같은 규칙).
 *
 * <p>왼쪽부터 읽으면 클라이언트가 직접 넣은 값이 된다. 오른쪽 끝은 우리 로드밸런서가 붙인 값이라 거기서부터 사설·루프백·링크 로컬·IPv6 유니크 로컬 주소를 건너뛴다.
 * 헤더가 없거나 공인 주소가 없으면 소켓의 원격 주소다. 핸드셰이크와 티어표 REST가 같은 규칙을 쓴다.
 */
public final class ClientIps {

  /** IPv4·IPv6 문자열만 — 호스트명 모양이면 이름 해석(DNS)을 타므로 애초에 거른다. */
  private static final Pattern IP_LITERAL = Pattern.compile("^[0-9a-fA-F.:]+$");

  /** IPv6 유니크 로컬(fc00::/7). */
  private static final int IPV6_UNIQUE_LOCAL_PREFIX = 0xFC;

  private ClientIps() {}

  /**
   * 헤더 줄이 여럿일 때 — 모든 줄을 보낸 순서대로 쉼표로 이어 {@link #resolve(String, String)}에 넘긴다.
   *
   * <p>첫 줄만 읽으면 클라이언트가 직접 넣은 줄이 키가 될 수 있다. 로드밸런서는 자기가 본 주소를 뒤쪽에 붙이므로, 줄을 이은 뒤 오른쪽부터 읽어야 그 값에 먼저
   * 닿는다.
   *
   * @param forwardedForLines {@code X-Forwarded-For} 헤더의 모든 줄(없으면 null 또는 빈 목록)
   * @param remoteAddress 소켓의 원격 주소
   */
  public static String resolve(List<String> forwardedForLines, String remoteAddress) {
    return resolve(
        forwardedForLines == null || forwardedForLines.isEmpty()
            ? null
            : String.join(",", forwardedForLines),
        remoteAddress);
  }

  /**
   * @param forwardedFor {@code X-Forwarded-For} 값(없으면 null)
   * @param remoteAddress 소켓의 원격 주소
   */
  public static String resolve(String forwardedFor, String remoteAddress) {
    if (forwardedFor != null && !forwardedFor.isBlank()) {
      String[] hops = forwardedFor.split(",");
      for (int i = hops.length - 1; i >= 0; i--) {
        String candidate = hops[i].trim();
        if (isPublic(candidate)) {
          return candidate;
        }
      }
    }
    return remoteAddress;
  }

  private static boolean isPublic(String candidate) {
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
