package com.yris.admin.cowatchbot.service.moderation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 금칙어 목록 — 기동 시 한 번 적재해 두는 불변 집합.
 *
 * <p>정본은 리소스 파일이고 갱신은 코드 변경·배포다. 목록이 「명백히 문제되는 표현만」이라 갱신이 드물고, 파일이면 변경이 코드 리뷰를 지난다. 대가는 오탐 수정이 배포를
 * 기다린다는 것이고, 그 완화가 {@link AllowList}다.
 *
 * <p>대조는 <b>부분 문자열</b>이다 — 정규화가 낱말 경계를 이미 지운 뒤라 "낱말 안에 우연히 들었다"를 기계가 가릴 수단이 사전뿐이고, 그 사전이 곧 허용 목록이다.
 */
@Component
public class ForbiddenWordList {

  private static final String RESOURCE = "cowatchbot/moderation/forbidden-words.txt";

  private final Set<String> words;

  ForbiddenWordList() {
    this.words = RoomTitleNormalizer.loadWords(RESOURCE);
  }

  /** 파일 없이 항목을 직접 주는 생성자 — 단위 테스트 픽스처용이다. 항목은 파일과 같은 규칙으로 정규화된다. */
  ForbiddenWordList(Collection<String> rawEntries) {
    this.words = RoomTitleNormalizer.normalizeEntries(rawEntries);
  }

  /** 적재된 항목 수 — 목록이 실제로 올라왔는지 확인하는 자리다. */
  public int size() {
    return words.size();
  }

  /**
   * 후보 안에서 걸린 구간을 전부 찾는다.
   *
   * <p>첫 걸림에서 멈추지 않는 이유: 앞선 걸림이 허용 낱말에 덮여 무시되고 뒤의 걸림만 남는 경우가 있다({@code 바보온달바보}).
   */
  List<Hit> hitsIn(String candidate) {
    List<Hit> hits = new ArrayList<>();
    for (String word : words) {
      int from = 0;
      int start = candidate.indexOf(word, from);
      while (start >= 0) {
        hits.add(new Hit(word, start, start + word.length()));
        from = start + 1;
        start = candidate.indexOf(word, from);
      }
    }
    return hits;
  }

  /** 걸린 낱말과 그 구간 {@code [start, end)}. */
  record Hit(String word, int start, int end) {}
}
