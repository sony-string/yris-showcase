package com.yris.core.common.ratelimit;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 레이트리밋 규칙 — 어느 경로를 무슨 키로 얼마나 허용할지.
 *
 * <p>규칙을 설정에 두는 것은 한도가 <b>운영 값</b>이기 때문이다: 남용이 관측되면 재배포 없이 조인다.
 *
 * <p>규칙마다 버킷이 따로다 — 한 버킷을 나눠 쓰면 문의 접수가 알림 신청의 한도를 소진한다.
 *
 * @param rules 등록 순서대로 대조하고 먼저 맞는 규칙 하나만 적용한다
 */
@ConfigurationProperties(prefix = "yris.rate-limit")
public record RateLimitProperties(List<Rule> rules) {

  public RateLimitProperties {
    rules = rules == null ? List.of() : List.copyOf(rules);
  }

  /**
   * 규칙 하나.
   *
   * @param name 버킷 키의 앞자리 — 규칙 이름을 바꾸면 기존 버킷과 끊어진다
   * @param path 경로 패턴({@code /v1/visitors/inquiries/*}). 비우면 필터가 걸지 않고 코드가 규칙 이름으로 센다({@link
   *     NamedRateLimiter}) — 같은 경로라도 요청의 뜻에 따라 한도가 갈려 경로로는 고를 수 없을 때다. 그때 {@code methods}·{@code
   *     silent}는 보지 않는다
   * @param methods 대상 메서드. 비어 있으면 전 메서드
   * @param key 키 종류 — {@code ip} 또는 {@code user}. 코드가 세는 규칙에서는 부르는 쪽이 넘기는 값의 종류를 적어 둔 것이다
   * @param burst 버킷 용량. 충전을 기다리지 않고 즉시 쓸 수 있는 최대치
   * @param silent 막을 때 429 대신 <b>성공과 같은 응답</b>을 낼지. 「요청이 너무 많다」고 알려 주면 그 응답이 곧 한도의 존재와 위치를 알려 주는
   *     신호가 된다 — 보내는 쪽은 간격만 벌려 다시 오고, 응답을 견줘 보면 어느 요청이 실제로 접수됐는지도 가려낸다. 그래서 접수처럼 막힌 사실 자체를 숨겨야 하는
   *     경로가 이 값을 켠다. 기본은 끔이다 — 사용자가 다시 시도할 수 있어야 하는 경로(알림 신청 등)에서 성공한 척하면 그쪽이 거짓말이 된다
   */
  public record Rule(
      String name,
      String path,
      List<String> methods,
      String key,
      int burst,
      Refill refill,
      boolean silent) {

    public Rule {
      methods = methods == null ? List.of() : methods.stream().map(String::toUpperCase).toList();
    }

    public boolean appliesTo(String method) {
      return methods.isEmpty() || methods.contains(method);
    }
  }

  /**
   * 충전 속도.
   *
   * @param tokens 주기마다 채우는 토큰 수
   * @param period 충전 주기
   */
  public record Refill(int tokens, Duration period) {}
}
