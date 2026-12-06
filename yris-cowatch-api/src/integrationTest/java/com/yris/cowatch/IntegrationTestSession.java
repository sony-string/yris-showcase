package com.yris.cowatch;

import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.platform.launcher.LauncherSession;
import org.junit.platform.launcher.LauncherSessionListener;

/**
 * 통합 테스트 JVM 하나가 테스트를 돌리기 전에 한 번 준비한다 — {@code META-INF/services}로 등록돼 Gradle·IDE 어느 쪽으로 돌려도 걸린다.
 *
 * <ul>
 *   <li>공유 컨테이너 네 개를 병렬로 띄운다({@link TestcontainersConfiguration#startAll()}). 처음 쓸 때 하나씩 뜨게 두면 첫
 *       컨텍스트가 접속 정보를 읽는 순서대로 기동 시간이 더해진다.
 *   <li>Awaitility 기본 폴 간격과 첫 확인 전 지연을 100ms에서 10ms로 둔다. 기본값이면 조건이 이미 참이어도 100ms를 쓰고 그 뒤로도 100ms
 *       단위로만 끝난다. 첫 확인 지연을 0이 아니라 10ms로 두는 건 「상태가 바뀐 직후 몇 ms 더 도는 일」에 기대던 대기가 곧바로 통과하지 않게 하려는 여유다.
 *       폴 간격을 직접 준 {@code await()}는 그 간격을 그대로 쓴다. 제한 시간({@code atMost})·{@code during}은 바꾸지 않는다.
 * </ul>
 */
public final class IntegrationTestSession implements LauncherSessionListener {

  @Override
  public void launcherSessionOpened(LauncherSession session) {
    TestcontainersConfiguration.startAll();
    Awaitility.setDefaultPollInterval(Duration.ofMillis(10));
    Awaitility.setDefaultPollDelay(Duration.ofMillis(10));
  }
}
