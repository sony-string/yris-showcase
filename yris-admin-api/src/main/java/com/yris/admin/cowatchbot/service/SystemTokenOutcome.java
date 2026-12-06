package com.yris.admin.cowatchbot.service;

/**
 * core 시스템 계정 첫 RT 발급 한 번의 결과(SPEC-FDH-336-admin-be §3.5). 예외 대신 값으로 돌려 호출부가 갈래마다 오류를 정하게 한다.
 *
 * <p>토큰을 담은 갈래는 {@link #toString()}에 값을 싣지 않는다 — 로그에 나갈 자리를 두지 않는다.
 */
public sealed interface SystemTokenOutcome {

  /** 200 — 비지 않은 첫 RT. 감독에 넘긴 뒤 부르는 쪽은 참조를 버린다. */
  record Issued(String refreshToken) implements SystemTokenOutcome {
    @Override
    public String toString() {
      return "Issued[***]";
    }
  }

  /**
   * 404 {@code system-account-not-found} — 읽은 뒤 지워졌다. 422 {@code cowatch-bot-account-deleted}로 접는다.
   */
  record AccountGone() implements SystemTokenOutcome {}

  /**
   * 그 밖 전부 — 연결 실패·시간 초과·200 인데 값이 빠짐·{@code type}이 다른 404·그 밖 상태. 503 {@code
   * upstream-unavailable}로 접는다.
   *
   * @param reason 진단용 — 상태 코드나 예외 클래스 이름만 쓴다
   */
  record Unavailable(String reason) implements SystemTokenOutcome {}
}
