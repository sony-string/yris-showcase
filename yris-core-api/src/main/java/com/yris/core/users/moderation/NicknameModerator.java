package com.yris.core.users.moderation;

import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사용자가 넣은 닉네임에 막는 낱말이 들었는지 판정한다 — 정규화 → 대조 → 예외 세 층의 진입점.
 *
 * <p>상태가 없고 DB·외부 호출도 없다. 목록은 기동 시 올린 불변 집합이라 요청 경로는 메모리 대조뿐이다.
 *
 * <p>막는 낱말 목록은 둘이다: 금칙어({@link ForbiddenWordList})와 운영진 사칭을 막는 예약어({@link ReservedWordList}). 두 목록은
 * 같은 후보·같은 대조·같은 허용 낱말 예외를 지나고, 걸린 목록만 판정 결과에 실린다(로그에서 갈라 보기 위해).
 *
 * <p>대조하는 문자열도 두 벌이다: 원문의 정규화 후보와, 영문 구간을 두벌식 자판으로 읽은 결과({@link DubeolsikReader})의 정규화 후보. 읽기 결과도
 * 원문과 <b>같은 정규화·같은 대조·같은 허용 낱말 예외</b>를 지난다 — 읽기만 다른 규칙으로 대조하면 같은 낱말이 원문으로는 풀리고 읽기로는 걸리는 어긋남이 생긴다.
 *
 * <p>서버가 발급한 이름은 이 판정을 타지 않는다 — 낱말 풀을 우리가 고르므로 걸릴 수가 없고, 발급 경로에 판정을 두면 "우리가 만든 이름이 우리 목록에 걸려 가입이
 * 실패하는" 경로가 생긴다.
 *
 * @see NicknameNormalizer
 */
@Component
@RequiredArgsConstructor
public class NicknameModerator {

  /**
   * 자판 읽기 후보에서 세는 걸림의 최소 길이(글자 수) — 한 음절짜리 낱말({@code 좆}·{@code 썅})은 읽기 후보에서 세지 않는다.
   *
   * <p>실측 근거: macOS 사전 23만 6천 단어를 소문자·첫 글자 대문자·전부 대문자로 펼친 70만 꼴 가운데 1만 2천 꼴이 온전한 음절로 읽혔고, 그중 읽기 때문에
   * 새로 막힌 19꼴이 <b>전부</b> 한 음절 {@code 썅}이었다({@code Tidal} → {@code 썅미}, {@code TIDELAND} → {@code
   * 썅띠뭉}). {@code T}(Shift → ㅆ)로 시작하는 평범한 영어 단어가 그대로 걸린다. 두 음절 이상의 걸림은 0이었다. 한 음절 읽기는 우연히 맞기 쉽고 원문
   * 후보와 달리 허용 낱말로 풀 길도 마땅치 않아(영어 단어마다 허용 낱말을 더해야 한다) 여기서는 세지 않는다. 그런 닉네임({@code Tid})은 AI 판정이 읽기 줄을
   * 함께 보고 거른다.
   */
  static final int MIN_KEYBOARD_READING_HIT_LENGTH = 2;

  private final ForbiddenWordList forbiddenWordList;
  private final ReservedWordList reservedWordList;
  private final AllowList allowList;

  /**
   * 판정 — 후보 하나라도 허용 구간 밖에서 막는 낱말을 품으면 차단이다.
   *
   * <p>도는 순서는 결과를 바꾸지 않는다(하나라도 걸리면 차단). 첫 걸림에서 바로 돌려주므로 로그에 남는 것도 그 하나다. 순서는 원문 후보 → 읽기 후보, 각각 금칙어
   * → 예약어다. 원문을 먼저 보므로 둘 다 걸리는 닉네임은 원문의 걸림으로 남는다 — 읽기로 걸렸다는 표시는 읽기로만 걸린 닉네임에만 붙는다.
   *
   * @param nickname 사용자 입력 닉네임({@code null} 아님) — 길이·문자 집합 검증은 호출자 몫이다
   */
  public Verdict check(String nickname) {
    Optional<Verdict> asTyped = firstHit(NicknameNormalizer.candidates(nickname), false);
    if (asTyped.isPresent()) {
      return asTyped.get();
    }
    return DubeolsikReader.read(nickname)
        .flatMap(reading -> firstHit(NicknameNormalizer.candidates(reading), true))
        .orElse(Verdict.passed());
  }

  /** 두 목록을 차례로 대조한다 — 금칙어 먼저. */
  private Optional<Verdict> firstHit(Set<String> candidates, boolean keyboardReading) {
    return firstHit(candidates, forbiddenWordList, Verdict.MatchedList.FORBIDDEN, keyboardReading)
        .or(
            () ->
                firstHit(
                    candidates, reservedWordList, Verdict.MatchedList.RESERVED, keyboardReading));
  }

  /** 허용 구간 밖의 첫 걸림. 읽기 후보면 {@link #MIN_KEYBOARD_READING_HIT_LENGTH}보다 짧은 낱말의 걸림은 세지 않는다. */
  private Optional<Verdict> firstHit(
      Set<String> candidates,
      WordList words,
      Verdict.MatchedList matchedList,
      boolean keyboardReading) {
    int minHitLength = keyboardReading ? MIN_KEYBOARD_READING_HIT_LENGTH : 1;
    for (String candidate : candidates) {
      for (WordList.Hit hit : words.hitsIn(candidate)) {
        if (hit.word().length() >= minHitLength
            && !allowList.covers(candidate, hit.start(), hit.end())) {
          return Optional.of(Verdict.rejected(matchedList, hit.word(), candidate, keyboardReading));
        }
      }
    }
    return Optional.empty();
  }
}
