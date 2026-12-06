package com.yris.core.users.moderation;

import java.util.Collection;
import org.springframework.stereotype.Component;

/**
 * 금칙어 목록 — 욕설·성적 노골 표현·모욕어. 기동 시 한 번 적재해 두는 불변 집합이다.
 *
 * <p>정본은 리소스 파일이고 갱신은 코드 변경·배포다. 목록이 「명백히 문제되는 표현만」이라 갱신이 드물고, 파일이면 변경이 코드 리뷰를 지난다. 대가는 오탐 수정이 배포를
 * 기다린다는 것이고, 그 완화가 {@link AllowList}다. 운영진 사칭 낱말은 여기 두지 않는다 — {@link ReservedWordList}가 맡는다.
 */
@Component
public class ForbiddenWordList extends WordList {

  private static final String RESOURCE = "users/moderation/forbidden-words.txt";

  ForbiddenWordList() {
    super(RESOURCE);
  }

  /** 파일 없이 항목을 직접 주는 생성자 — 단위 테스트 픽스처용이다. 항목은 파일과 같은 규칙으로 정규화된다. */
  ForbiddenWordList(Collection<String> rawEntries) {
    super(rawEntries);
  }
}
