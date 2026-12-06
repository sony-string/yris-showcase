package com.yris.admin.common.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 같이보기 시계 봇 설정({@code yris.cowatch-bot.*}, SPEC-FDH-307-admin-be §3.10) — 봇 서버 감독 주소와 토큰 둘.
 *
 * <p>로컬 기본값은 {@code application.yaml}에 있고 qa·prod 는 비운다. 비어도 앱은 뜬다 — 감독 클라이언트가 요청하지 않고 「쓸 수 없음」으로
 * 처리해 조회는 200 {@code reachable=false}, 명령은 503 {@code bot-server-unavailable}이다. core 내부 주소는 이 묶음이
 * 아니라 {@link CoreInternalProperties}다(비면 기동 실패).
 *
 * @param supervisor 감독 REST(ARCH-FDH-307 §5 ②)
 */
@ConfigurationProperties("yris.cowatch-bot")
public record CowatchBotProperties(Supervisor supervisor) {

  public CowatchBotProperties {
    supervisor = supervisor == null ? new Supervisor(null, null) : supervisor;
  }

  /**
   * 감독 주소·토큰. 빈 값은 빈 문자열로 묶는다.
   *
   * @param url 예: {@code http://cowatch-bot.internal.example:8090}
   * @param token {@code X-Bot-Supervisor-Token}으로 보내는 공유 비밀
   */
  public record Supervisor(String url, String token) {

    public Supervisor {
      url = url == null ? "" : url.strip();
      token = token == null ? "" : token.strip();
    }

    /** 주소와 토큰이 모두 있는가 — 하나라도 비면 감독을 부르지 않는다. */
    public boolean configured() {
      return !url.isEmpty() && !token.isEmpty();
    }

    @Override
    public String toString() {
      // 토큰은 싣지 않는다 — 설정 덤프·예외 로그에 나가는 자리다(NFR-1).
      return "Supervisor[url=%s, token=%s]".formatted(url, token.isEmpty() ? "<empty>" : "***");
    }
  }
}
