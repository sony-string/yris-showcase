package com.yris.core.users.moderation;

import java.util.Collection;
import org.springframework.stereotype.Component;

/**
 * 예약어 목록 — 서비스 이름과 운영 권한을 뜻하는 직함. 다른 사용자가 운영진·공식 계정으로 믿을 수 있는 닉네임을 막는다.
 *
 * <p>대조 규칙은 금칙어와 같다({@link WordList}: 같은 정규화·같은 부분 문자열 대조, {@link NicknameModerator}에서 같은 허용 낱말
 * 예외·같은 자판 읽기 후보). 파일만 따로 두는 것은 로그에서 금칙어와 갈라 보기 위해서다 — 오탐 신고를 받았을 때 욕설 목록을 볼지 사칭 목록을 볼지가 로그 한 칸으로
 * 정해진다. 차단 응답은 금칙어와 똑같다.
 *
 * <p>짧아서 평범한 낱말을 대량으로 무는 직함({@code gm}·{@code mod}·{@code dev})은 목록에 넣지 않고 AI 판정의 사칭 질문에 맡긴다.
 */
@Component
public class ReservedWordList extends WordList {

  private static final String RESOURCE = "users/moderation/reserved-words.txt";

  ReservedWordList() {
    super(RESOURCE);
  }

  /** 파일 없이 항목을 직접 주는 생성자 — 단위 테스트 픽스처용이다. 항목은 파일과 같은 규칙으로 정규화된다. */
  ReservedWordList(Collection<String> rawEntries) {
    super(rawEntries);
  }
}
