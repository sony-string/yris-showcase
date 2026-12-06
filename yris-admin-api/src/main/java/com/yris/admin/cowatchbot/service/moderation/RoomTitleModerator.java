package com.yris.admin.cowatchbot.service.moderation;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 방제에 금칙어가 들었는지 판정한다 — 정규화 → 대조 → 예외 세 층의 진입점.
 *
 * <p>core의 닉네임 판정기와 목록 파일을 옮겨 온 것이다. 방 생성이 core 장애와 무관하게 외부 호출 없이 판정하려는 것이고, 옮긴 뒤로는 core와 동기화하지
 * 않는다. 옮기며 바꾼 것은 숫자 치환을 뺀 것 하나다({@link ConfusableMap}).
 *
 * <p>상태가 없고 DB·외부 호출도 없다. 목록은 기동 시 올린 불변 집합이라 요청 경로는 메모리 대조뿐이다.
 *
 * @see RoomTitleNormalizer
 */
@Component
@RequiredArgsConstructor
public class RoomTitleModerator {

  private final ForbiddenWordList forbiddenWordList;
  private final AllowList allowList;

  /**
   * 판정 — 후보 하나라도 허용 구간 밖에서 금칙어를 품으면 차단이다.
   *
   * <p>후보·목록을 도는 순서는 결과를 바꾸지 않는다(하나라도 걸리면 차단). 첫 걸림에서 바로 돌려주므로 로그에 남는 것도 그 하나다.
   *
   * @param title 앞뒤 공백을 걷은 방제({@code null} 아님) — 길이·문자 검증은 호출자 몫이다
   */
  public Verdict check(String title) {
    for (String candidate : RoomTitleNormalizer.candidates(title)) {
      for (ForbiddenWordList.Hit hit : forbiddenWordList.hitsIn(candidate)) {
        if (!allowList.covers(candidate, hit.start(), hit.end())) {
          return Verdict.rejected(hit.word(), candidate);
        }
      }
    }
    return Verdict.passed();
  }
}
