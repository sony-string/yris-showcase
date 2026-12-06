package com.yris.core.users.moderation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 막는 낱말 목록의 공통 몸체 — 기동 시 한 번 적재한 불변 집합과 부분 문자열 대조.
 *
 * <p>금칙어({@link ForbiddenWordList})와 예약어({@link ReservedWordList})가 이 한 벌을 쓴다. 두 목록이 적재·정규화·대조를 따로
 * 가지면 한쪽만 고쳐도 컴파일이 통과하고, 그 어긋남은 "같은 우회 표기가 한 목록에서만 안 걸린다"로만 드러난다. 목록을 둘로 가르는 까닭은 규칙이 아니라 <b>로그</b>다
 * — 걸린 목록이 판정 결과에 실려 욕설 신고와 사칭 신고를 갈라 볼 수 있다.
 *
 * <p>대조는 <b>부분 문자열</b>이다 — 정규화가 낱말 경계를 이미 지운 뒤라 "낱말 안에 우연히 들었다"를 기계가 가릴 수단이 사전뿐이고, 그 사전이 곧 허용
 * 목록({@link AllowList})이다.
 */
abstract class WordList {

  private final Set<String> words;

  /** 리소스 파일에서 적재한다 — 항목은 입력과 같은 규칙으로 정규화된다({@link NicknameNormalizer#loadWords}). */
  WordList(String classpathResource) {
    this.words = NicknameNormalizer.loadWords(classpathResource);
  }

  /** 파일 없이 항목을 직접 받는다 — 단위 테스트 픽스처용이다. 항목은 파일과 같은 규칙으로 정규화된다. */
  WordList(Collection<String> rawEntries) {
    this.words = NicknameNormalizer.normalizeEntries(rawEntries);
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
