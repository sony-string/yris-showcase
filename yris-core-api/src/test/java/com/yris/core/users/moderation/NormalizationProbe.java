package com.yris.core.users.moderation;

import java.util.List;

/**
 * 정규화 후보 목록을 패키지 밖에 보여 주는 창구 — 로컬 시험 주소({@code LocalNicknameModerationController})가 쓴다.
 *
 * <p>{@link NicknameNormalizer}는 패키지 밖에 열지 않는다. 판정의 진입점은 {@link NicknameModerator} 하나여야 해서다. 시험 도구
 * 때문에 운영 코드의 공개 범위를 넓히지 않으려고, 같은 패키지 이름의 이 클래스를 테스트 소스셋에 둔다. 배포 jar에는 main 산출물만 실리므로 이 창구도 따라가지
 * 않는다.
 */
public final class NormalizationProbe {

  private NormalizationProbe() {}

  /**
   * 금칙어 판정이 대조하는 원문 후보 집합 그대로다. 집합의 순회 순서는 실행마다 다르므로 보기 좋게 정렬만 한다.
   *
   * @param nickname 사용자 입력 닉네임({@code null} 아님)
   */
  public static List<String> candidates(String nickname) {
    return NicknameNormalizer.candidates(nickname).stream().sorted().toList();
  }

  /**
   * 자판 읽기 — 금칙어 판정과 AI 판정이 함께 쓰는 {@link DubeolsikReader} 결과 그대로다.
   *
   * @return 읽힌 구간이 없으면 {@code null}
   */
  public static String keyboardReading(String nickname) {
    return DubeolsikReader.read(nickname).orElse(null);
  }

  /**
   * 금칙어 판정이 대조하는 자판 읽기 후보 집합 그대로다(정렬). 읽기가 없으면 빈 목록이다.
   *
   * <p>한 음절짜리 걸림을 세지 않는 규칙({@link NicknameModerator#MIN_KEYBOARD_READING_HIT_LENGTH})은 후보가 아니라 대조에
   * 걸린다 — 후보 목록은 원문 후보와 같은 정규화만 거친 문자열이다.
   */
  public static List<String> keyboardReadingCandidates(String nickname) {
    return DubeolsikReader.read(nickname)
        .map(reading -> NicknameNormalizer.candidates(reading).stream().sorted().toList())
        .orElse(List.of());
  }
}
