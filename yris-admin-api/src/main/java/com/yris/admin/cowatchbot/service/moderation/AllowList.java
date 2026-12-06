package com.yris.admin.cowatchbot.service.moderation;

import java.util.Collection;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 허용 낱말 목록 — 부분 문자열 차단이 만드는 오탐을 구간으로 걷어낸다.
 *
 * <p>덮는 판정은 <b>완전 포함</b>이다: 걸린 구간이 허용 낱말 구간 안에 통째로 들어 있어야 무시한다. 부분만 겹치면 무시하지 않는다 — 겹치기만 해도 봐주면 허용
 * 낱말을 앞에 붙이는 것이 그대로 우회 수단이 된다.
 */
@Component
public class AllowList {

  private static final String RESOURCE = "cowatchbot/moderation/allow-words.txt";

  private final Set<String> words;

  AllowList() {
    this.words = RoomTitleNormalizer.loadWords(RESOURCE);
  }

  /** 파일 없이 항목을 직접 주는 생성자 — 단위 테스트 픽스처용이다. {@link ForbiddenWordList}와 같은 규칙으로 정규화된다. */
  AllowList(Collection<String> rawEntries) {
    this.words = RoomTitleNormalizer.normalizeEntries(rawEntries);
  }

  /** 적재된 항목 수 — 목록이 실제로 올라왔는지 확인하는 자리다. */
  public int size() {
    return words.size();
  }

  /** 걸린 구간 {@code [start, end)}를 통째로 덮는 허용 낱말이 후보 안에 있는가. */
  boolean covers(String candidate, int start, int end) {
    for (String word : words) {
      int from = 0;
      int allowStart = candidate.indexOf(word, from);
      while (allowStart >= 0) {
        if (allowStart <= start && end <= allowStart + word.length()) {
          return true;
        }
        from = allowStart + 1;
        allowStart = candidate.indexOf(word, from);
      }
    }
    return false;
  }
}
