package com.yris.admin.member.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.SiblingRepos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 형식·코드 규칙 두 벌의 대조(ARCH-FDH-294 §7 · ARCH-FDH-336 §7) — 어드민 사본이 core-api 원본과 같은 글자인가.
 *
 * <p>사본을 손으로 맞추면 FDH-128이 규칙을 바꾼 날 어드민 저장값만 회원 경로와 달라진다. 그래서 형제 레포의 원문에서 정규식을 직접 뽑아 상수와 비교한다 — 원본이
 * 바뀌면 이 테스트가 먼저 빨개진다. 형제 레포가 없으면 스키마 적재와 같은 문구로 실패한다.
 */
class NicknameRulesTest {

  private static final String CORE_PROFILE_UPDATE_REQUEST =
      "yris-core-api/src/main/java/com/yris/core/users/dto/api/external/request/ProfileUpdateRequest.java";

  private static final String CORE_NICKNAME_CODES =
      "yris-core-api/src/main/java/com/yris/core/users/nickname/NicknameCodes.java";

  private static final String CORE_USER_PROFILE_SERVICE =
      "yris-core-api/src/main/java/com/yris/core/users/service/UserProfileService.java";

  /** {@code nickname} 컴포넌트에 붙은 {@code @Pattern(regexp = "…")}의 문자열 리터럴. */
  private static final Pattern NICKNAME_PATTERN_LITERAL =
      Pattern.compile(
          "@Pattern\\(regexp\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\)\\s*String\\s+nickname\\b");

  @Test
  @DisplayName("케이스 41 — core ProfileUpdateRequest 원문의 nickname regexp 가 NicknameRules 상수와 같다")
  void formatRegexMatchesCoreSource() throws IOException {
    String source =
        Files.readString(SiblingRepos.file(CORE_PROFILE_UPDATE_REQUEST), StandardCharsets.UTF_8);
    Matcher matcher = NICKNAME_PATTERN_LITERAL.matcher(source);

    assertThat(matcher.find()).as("원문에서 nickname 의 @Pattern 을 찾지 못했다 — 원본 구조가 바뀌었다").isTrue();
    assertThat(unescapeJava(matcher.group(1))).isEqualTo(NicknameRules.FORMAT_REGEX);
  }

  @Test
  @DisplayName("FDH-341 케이스 20 — core NicknameCodes.BOUND·MAX_CODE_ATTEMPTS 원문이 사본 상수와 같다")
  void codeRulesMatchCoreSource() throws IOException {
    String codes = Files.readString(SiblingRepos.file(CORE_NICKNAME_CODES), StandardCharsets.UTF_8);
    String service =
        Files.readString(SiblingRepos.file(CORE_USER_PROFILE_SERVICE), StandardCharsets.UTF_8);

    assertThat(intLiteral(codes, "BOUND")).isEqualTo(NicknameRules.CODE_BOUND);
    assertThat(intLiteral(service, "MAX_CODE_ATTEMPTS")).isEqualTo(NicknameRules.MAX_CODE_ATTEMPTS);
  }

  /** {@code static final int NAME = <10진 리터럴>;}의 값 — 밑줄 허용. */
  private static int intLiteral(String source, String name) {
    Matcher matcher =
        Pattern.compile("static\\s+final\\s+int\\s+" + name + "\\s*=\\s*([0-9_]+)\\s*;")
            .matcher(source);
    assertThat(matcher.find()).as("원문에서 %s 를 찾지 못했다 — 원본 구조가 바뀌었다", name).isTrue();
    return Integer.parseInt(matcher.group(1).replace("_", ""));
  }

  @Test
  @DisplayName("표시는 0 채움 6자리다 — 123 은 000123")
  void formatsCodeWithZeroPadding() {
    assertThat(NicknameRules.format(123)).isEqualTo("000123");
    assertThat(NicknameRules.format(0)).isEqualTo("000000");
    assertThat(NicknameRules.format(999_999)).isEqualTo("999999");
  }

  @Test
  @DisplayName("난수는 0 이상 999,999 이하다")
  void drawsWithinSixDigits() {
    NicknameRules rules = new NicknameRules();
    for (int i = 0; i < 1_000; i++) {
      assertThat(rules.drawCode()).isBetween(0, 999_999);
    }
  }

  /** 자바 문자열 리터럴의 백슬래시 이스케이프를 푼다 — 정규식에 {@code \\d} 같은 것이 생겨도 원래 글자로 비교한다. */
  private static String unescapeJava(String literal) {
    StringBuilder out = new StringBuilder(literal.length());
    for (int i = 0; i < literal.length(); i++) {
      char c = literal.charAt(i);
      if (c == '\\' && i + 1 < literal.length()) {
        out.append(literal.charAt(++i));
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }
}
