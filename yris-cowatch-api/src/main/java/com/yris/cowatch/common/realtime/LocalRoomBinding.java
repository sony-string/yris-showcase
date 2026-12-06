package com.yris.cowatch.common.realtime;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 서버 한 대 구현 — 묶을 브로커가 없어 늘 확인된 것으로 돌려준다.
 *
 * <p>대체 구현이다({@code stub} 프로파일 전용). 그 밖의 프로파일은 방마다 참조 수를 세어 브로커 바인딩을 묶고 푸는 구현을 쓴다.
 */
@Component
@Profile("stub")
public class LocalRoomBinding implements RoomBinding {

  @Override
  public BindStatus acquire(String roomId) {
    return BindStatus.CONFIRMED;
  }

  @Override
  public void release(String roomId) {
    // 묶은 것이 없어 풀 것도 없다.
  }
}
