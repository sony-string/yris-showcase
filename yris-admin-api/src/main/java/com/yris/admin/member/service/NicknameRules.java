package com.yris.admin.member.service;

import java.security.SecureRandom;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 닉네임 형식 검사와 식별 코드 발급 — core-api 의 규칙을 <strong>글자 그대로</strong> 옮긴 사본이다(SD-4 · SPEC-FDH-294-admin-be
 * §3.4).
 *
 * <p>원본(이 셋이 바뀌면 여기도 같이 바꾼다):
 *
 * <ul>
 *   <li>형식 정규식 — {@code
 *       yris-core-api/src/main/java/com/yris/core/users/dto/api/external/request/ProfileUpdateRequest.java}의
 *       {@code nickname} {@code @Pattern}
 *   <li>코드 난수·표시 — {@code
 *       yris-core-api/src/main/java/com/yris/core/users/nickname/NicknameCodes.java}
 *   <li>겹침 확인·재발급 상한 — {@code
 *       yris-core-api/src/main/java/com/yris/core/users/service/UserProfileService.java}의 {@code
 *       issueNicknameCode}
 * </ul>
 *
 * <p>정규식·코드 상한·재발급 상한이 원본과 같은지는 {@code NicknameRulesTest}가 형제 레포 원문에서 뽑아 대조한다(ARCH-FDH-294 §7 ·
 * ARCH-FDH-336 §7). 봇 시스템 계정 만들기도 같은 {@link #issueCode}를 쓴다(SPEC-FDH-336-admin-be §5.2). 다듬기는 없다 —
 * core 컨트롤러도 입력값을 그대로 검사·저장한다. 금칙어 검사는 하지 않는다(SD-4).
 *
 * <p>빈인 이유: 난수 한 번({@link #drawCode()})을 테스트가 갈아 끼워 0 채움 표시와 겹침 재발급을 확인한다.
 */
@Component
public class NicknameRules {

  /** core {@code ProfileUpdateRequest}의 {@code nickname} 정규식 — 전체 일치로 검사한다. */
  public static final String FORMAT_REGEX = "^(?=.*[가-힣A-Za-z])[가-힣A-Za-z0-9]{1,20}$";

  /** 겹침 재발급 상한 — core {@code UserProfileService.MAX_CODE_ATTEMPTS}와 같다. */
  static final int MAX_CODE_ATTEMPTS = 5;

  /** 코드 난수 상한(제외) — core {@code NicknameCodes.BOUND}와 같다. */
  static final int CODE_BOUND = 1_000_000;

  private static final Pattern FORMAT = Pattern.compile(FORMAT_REGEX);
  private static final SecureRandom RANDOM = new SecureRandom();

  /** 형식에 맞는가 — {@code null}은 부르기 전에 본문 검사가 막는다. */
  public static boolean matchesFormat(String nickname) {
    return FORMAT.matcher(nickname).matches();
  }

  /** 표시용 0 채움 6자리 — 저장값 {@code 123}이 {@code 000123}이 된다(core {@code NicknameCodes.format}). */
  public static String format(long code) {
    return "%06d".formatted(code);
  }

  /** 0 이상 999,999 이하의 난수 하나(core {@code NicknameCodes.issue}). */
  public int drawCode() {
    return RANDOM.nextInt(CODE_BOUND);
  }

  /**
   * 그 닉네임에서 아직 쓰이지 않은 코드를 뽑는다 — 이미 쓰인 조합이면 다시 뽑고, {@value #MAX_CODE_ATTEMPTS}회 모두 겹치면 던진다.
   *
   * <p>예외 메시지에 닉네임을 넣지 않는다(core 원본과 다른 단 한 곳). 이 메시지는 500 로그로 나가고, 회원 관리는 닉네임을 로그에 남기지 않는다(LD-7).
   *
   * @param taken 그 (닉네임, 코드) 조합이 이미 있는가 — core 트랜잭션 안의 조회
   */
  public long issueCode(String nickname, BiPredicate<String, Long> taken) {
    for (int attempt = 0; attempt < MAX_CODE_ATTEMPTS; attempt++) {
      long code = drawCode();
      if (!taken.test(nickname, code)) {
        return code;
      }
    }
    throw new IllegalStateException("닉네임 코드 발급에 %d회 실패했습니다".formatted(MAX_CODE_ATTEMPTS));
  }
}
