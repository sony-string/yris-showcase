package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClientIpsTest {

  @ParameterizedTest(name = "XFF [{0}] → {1}")
  @CsvSource(
      delimiter = '|',
      value = {
        "10.0.0.5, 203.0.113.7, 10.1.1.1 | 203.0.113.7",
        "198.51.100.9, 203.0.113.7 | 203.0.113.7",
        "fc00::1 | 192.0.2.1",
        "127.0.0.1, 169.254.1.1, 192.168.0.1 | 192.0.2.1",
        "evil.example | 192.0.2.1",
        "2001:db8:1::5 | 2001:db8:1::5",
        "' ' | 192.0.2.1"
      })
  @DisplayName("X-Forwarded-For를 오른쪽부터 읽어 첫 공인 주소를 쓰고, 없으면 원격 주소다 — 호스트명은 주소로 보지 않는다")
  void resolvesFromRight(String forwardedFor, String expected) {
    assertThat(ClientIps.resolve(forwardedFor, "192.0.2.1")).isEqualTo(expected);
  }

  @Test
  @DisplayName("헤더가 여러 줄이면 모든 줄을 이어 오른쪽부터 읽는다 — 첫 줄(보낸 쪽이 넣은 값)이 키가 되지 않는다")
  void joinsAllHeaderLines() {
    assertThat(ClientIps.resolve(List.of("6.6.6.6", "203.0.113.7"), "192.0.2.1"))
        .isEqualTo("203.0.113.7");
    assertThat(ClientIps.resolve(List.of("6.6.6.6", "203.0.113.7, 10.1.1.1"), "192.0.2.1"))
        .isEqualTo("203.0.113.7");
  }

  @Test
  @DisplayName("헤더 줄이 없으면 원격 주소다")
  void fallsBackWithoutLines() {
    assertThat(ClientIps.resolve((List<String>) null, "192.0.2.1")).isEqualTo("192.0.2.1");
    assertThat(ClientIps.resolve(List.of(), "192.0.2.1")).isEqualTo("192.0.2.1");
  }
}
