package com.yris.admin.cowatchbot.service;

import com.yris.admin.cowatchbot.exception.CowatchBotException;
import com.yris.admin.crossdb.cowatch.entity.Provider;
import java.io.Serial;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * 본문·경로 형식 검사(SPEC-FDH-307-admin-be §3.1·§3.2 형식 열·§3.3 · SPEC-FDH-336-admin-be §3.2·§3.3) — JSON
 * 타입을 그대로 본다. 문자열 {@code "3"}을 숫자로, 숫자 {@code 3}을 문자열로 받아 주지 않는다.
 *
 * <p>형식 위반은 400 {@code invalid-request}이고 {@code detail}은 {@code <칸 경로> is invalid}다(값은 싣지 않는다). 값
 * 규칙(범위·글자·작품·회차)은 {@link CowatchBotSettingsValidator} 몫이다. 모르는 칸은 무시한다.
 *
 * <p>감독이 돌려준 봇 {@code settings}의 모양 검사(SPEC §3.7)도 같은 형식 열을 쓴다 — 그때는 대기 안내가 필수다({@link
 * #storedSettings}).
 */
final class CowatchBotRequestValidator {

  /** 시스템 계정 닉네임 상한 — 코드 포인트로 센다. DB {@code user_profiles.nickname VARCHAR(50)}과 같은 단위다. */
  static final int NICKNAME_MAX_CODE_POINTS = 50;

  private static final Pattern UUID_TEXT =
      Pattern.compile(
          "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

  private CowatchBotRequestValidator() {}

  /**
   * 요청 본문의 {@code settings} 객체. {@code waitNotice}가 없거나 null 이면 {@link
   * BotSettings.WaitNotice#DEFAULT}로 채운다(SPEC §3.3).
   */
  static BotSettings settings(JsonNode node) {
    try {
      return parseSettings(node, "settings", true);
    } catch (FormatViolation violation) {
      throw CowatchBotException.invalidRequest(violation.field());
    }
  }

  /**
   * 감독이 돌려준 봇 {@code settings} — 형식 열만 보고 값 열은 보지 않는다. 대기 안내가 빠지면 모양이 다른 것이다(SPEC §3.7).
   *
   * @throws FormatViolation 처음 어긋난 칸 경로
   */
  static BotSettings storedSettings(JsonNode node) {
    return parseSettings(node, "settings", false);
  }

  private static BotSettings parseSettings(JsonNode node, String path, boolean defaultNotice) {
    if (node == null || !node.isObject()) {
      throw new FormatViolation(path);
    }
    return new BotSettings(
        positiveLong(node.get("cowatchTitleId"), path + ".cowatchTitleId"),
        positiveLong(node.get("startCowatchEpisodeId"), path + ".startCowatchEpisodeId"),
        positiveLong(node.get("endCowatchEpisodeId"), path + ".endCowatchEpisodeId"),
        string(node.get("roomTitle"), path + ".roomTitle"),
        bool(node.get("reopenAfterFinal"), path + ".reopenAfterFinal"),
        jsonInteger(node.get("endTrimSec"), path + ".endTrimSec"),
        waitNotice(node.get("waitNotice"), path + ".waitNotice", defaultNotice),
        provider(node.get("provider"), path + ".provider", defaultNotice));
  }

  /**
   * {@code settings.provider}(SPEC-FDH-409-admin §3.6) — {@code "NETFLIX"}·{@code "TVING"}·{@code
   * "COUPANG_PLAY"}만. 칸이 없거나 null이면 요청은 null(흐름이 채운다), 감독 응답은 {@code NETFLIX}(옛 저장값).
   */
  private static Provider provider(JsonNode node, String path, boolean request) {
    if (node == null || node.isNull()) {
      return request ? null : Provider.NETFLIX;
    }
    if (node.isString()) {
      for (Provider provider : Provider.values()) {
        if (provider.name().equals(node.asString())) {
          return provider;
        }
      }
    }
    throw new FormatViolation(path);
  }

  /** {@code settings.waitNotice} — 객체면 세 칸 필수, 없거나 null 이면 기본값(요청) 또는 위반(감독 응답). */
  private static BotSettings.WaitNotice waitNotice(
      JsonNode node, String path, boolean defaultNotice) {
    if (defaultNotice && (node == null || node.isNull())) {
      return BotSettings.WaitNotice.DEFAULT;
    }
    if (node == null || !node.isObject()) {
      throw new FormatViolation(path);
    }
    return new BotSettings.WaitNotice(
        jsonInteger(node.get("leadSec"), path + ".leadSec"),
        string(node.get("nextEpisodeText"), path + ".nextEpisodeText"),
        string(node.get("finalEpisodeText"), path + ".finalEpisodeText"));
  }

  /** {@code applyMode} — 없음·null 은 null, 그 밖은 두 값 중 하나(SPEC §3.1). */
  static ApplyMode applyMode(JsonNode node) {
    if (node == null || node.isNull()) {
      return null;
    }
    if (node.isString()) {
      for (ApplyMode mode : ApplyMode.values()) {
        if (mode.name().equals(node.asString())) {
          return mode;
        }
      }
    }
    throw CowatchBotException.invalidRequest("applyMode");
  }

  /**
   * 시스템 계정 만들기 본문의 {@code nickname}(SPEC-FDH-336-admin-be §3.2) — 최상위가 객체이고 그 칸이 JSON 문자열, 코드 포인트
   * 1~{@value #NICKNAME_MAX_CODE_POINTS}. <strong>다듬지 않는다</strong> — 공백만 든 값·앞뒤 공백·개행·제어 문자도 그대로
   * 돌려준다(SD-2). 모르는 키는 무시한다.
   *
   * <p>값을 예외 메시지에 싣지 않는다.
   */
  static String nickname(JsonNode body) {
    JsonNode node = body == null || !body.isObject() ? null : body.get("nickname");
    if (node == null || !node.isString()) {
      throw CowatchBotException.invalidRequest("nickname");
    }
    String nickname = node.asString();
    int length = nickname.codePointCount(0, nickname.length());
    if (length == 0 || length > NICKNAME_MAX_CODE_POINTS) {
      throw CowatchBotException.invalidRequest("nickname");
    }
    return nickname;
  }

  /**
   * 봇 추가 본문의 {@code accountUid} — JSON 문자열이고 대소문자를 가리지 않는 UUID 정식 표기(SPEC-FDH-336-admin-be §3.3).
   */
  static UUID accountUid(JsonNode node) {
    if (node == null || !node.isString()) {
      throw CowatchBotException.invalidRequest("accountUid");
    }
    return uuidText(node.asString())
        .orElseThrow(() -> CowatchBotException.invalidRequest("accountUid"));
  }

  /** 계정 지우기 경로 {@code uid} — 봇 경로와 같은 표기 규칙. 아니면 감독을 부르지 않고 400 이다. */
  static UUID accountPath(String raw) {
    return uuidText(raw).orElseThrow(() -> CowatchBotException.invalidRequest("uid"));
  }

  /** 경로 {@code botId} — 대소문자를 가리지 않는 UUID 정식 표기. 감독에는 소문자로 보낸다(SPEC §3.1). */
  static UUID botId(String raw) {
    return uuidText(raw).orElseThrow(() -> CowatchBotException.invalidRequest("botId"));
  }

  /** 대소문자를 가리지 않는 UUID 정식 표기면 그 값. 감독 응답의 {@code botId}·{@code userUid}를 읽을 때도 쓴다. */
  static Optional<UUID> uuidText(String raw) {
    if (raw == null || !UUID_TEXT.matcher(raw).matches()) {
      return Optional.empty();
    }
    return Optional.of(UUID.fromString(raw.toLowerCase(Locale.ROOT)));
  }

  private static boolean bool(JsonNode node, String name) {
    if (node == null || !node.isBoolean()) {
      throw new FormatViolation(name);
    }
    return node.asBoolean();
  }

  private static String string(JsonNode node, String name) {
    if (node == null || !node.isString()) {
      throw new FormatViolation(name);
    }
    return node.asString();
  }

  private static long positiveLong(JsonNode node, String name) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
      throw new FormatViolation(name);
    }
    long value = node.asLong();
    if (value <= 0) {
      throw new FormatViolation(name);
    }
    return value;
  }

  /** JSON 정수 — 범위는 보지 않는다. {@code long}을 넘으면 부호대로 끝값으로 접는다(값 검사가 범위 밖으로 건다). 소수·문자열·null 은 위반이다. */
  private static long jsonInteger(JsonNode node, String name) {
    if (node == null || !node.isIntegralNumber()) {
      throw new FormatViolation(name);
    }
    if (node.canConvertToLong()) {
      return node.asLong();
    }
    return node.bigIntegerValue().signum() < 0 ? Long.MIN_VALUE : Long.MAX_VALUE;
  }

  /** 형식 위반 하나 — 처음 어긋난 칸 경로만 든다. 요청 경로는 400 으로, 감독 응답 모양 검사는 그 봇을 빼는 데 쓴다. 스택을 만들지 않는다(흐름 제어용). */
  static final class FormatViolation extends RuntimeException {

    @Serial private static final long serialVersionUID = 1L;

    private final String field;

    FormatViolation(String field) {
      super(field, null, false, false);
      this.field = field;
    }

    String field() {
      return field;
    }
  }
}
