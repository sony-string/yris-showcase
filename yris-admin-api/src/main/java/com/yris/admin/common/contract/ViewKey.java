package com.yris.admin.common.contract;

/**
 * 물질화된 뷰 하나를 가리키는 <strong>콜론 4튜플</strong> — {@code {작품}:{경계 회차}:{언어}:{블록 종류}}.
 *
 * <p>어드민의 여러 화면이 같은 문자열로 뷰를 지목한다(개요 탭의 미소화 명령 좁히기, 블록 검수 화면의 대상 지정). 그래서 형태 판정이 화면마다 따로 서면 같은 값이 한
 * 곳에서는 통과하고 다른 곳에서는 거절되는 어긋남이 생긴다 — 파서를 공용 자리에 하나만 둔다.
 *
 * <p><strong>블록 종류를 닫힌 열거로 검사하지 않는다.</strong> 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 정상 값을 거절하는 쪽으로
 * 실패한다. 여기서 보는 것은 «네 자리가 채워졌는가»와 «앞 두 자리가 양의 정수인가»까지다.
 *
 * <p>실패를 {@link IllegalArgumentException}으로 낸다. 어느 오류 코드로 접힐지는 부르는 화면이 정할 일이라, 공용 값 타입이 특정 도메인의 실패
 * 어휘를 알지 않는다.
 *
 * @param animeId 대상 뷰가 속한 작품
 * @param boundaryN 스포일러 경계 회차 — 이 회차까지 본 사람에게 안전한 내용만 담긴 누적 뷰라는 뜻이다
 * @param lang 뷰 언어
 * @param blockType 블록 종류
 */
public record ViewKey(long animeId, int boundaryN, String lang, String blockType) {

  private static final String SEPARATOR = ":";

  private static final int PART_COUNT = 4;

  /**
   * 문자열을 4튜플로 읽는다.
   *
   * <p>빈 자리를 남기는 분할({@code split}의 상한 −1)을 쓴다. 기본 분할은 끝의 빈 조각을 지워, {@code "21:1:ko:"}처럼 마지막 자리가 빈
   * 값이 <strong>세 자리짜리</strong>로 보이는 대신 «네 자리인데 하나가 비었다»로 보이게 하기 위해서다.
   *
   * @param raw 콜론으로 이은 네 값
   * @return 읽어 낸 뷰 키
   * @throws IllegalArgumentException 자리 수가 넷이 아니거나, 앞 두 자리가 양의 정수가 아니거나, 뒤 두 자리가 비었을 때
   */
  public static ViewKey parse(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("viewKey is required");
    }
    String[] parts = raw.split(SEPARATOR, -1);
    if (parts.length != PART_COUNT) {
      throw new IllegalArgumentException(
          "viewKey must have %d colon-separated parts: %s".formatted(PART_COUNT, raw));
    }
    long animeId = positiveNumber(parts[0], "animeId", raw);
    long boundaryN = positiveNumber(parts[1], "boundaryN", raw);
    if (boundaryN > Integer.MAX_VALUE) {
      throw new IllegalArgumentException("viewKey boundaryN is out of range: %s".formatted(raw));
    }
    return new ViewKey(
        animeId, (int) boundaryN, text(parts[2], "lang", raw), text(parts[3], "blockType", raw));
  }

  /**
   * 네 값을 콜론으로 잇는다 — {@link #parse(String)}의 반대 방향이다.
   *
   * <p>지금까지 이 타입은 읽기만 했다. 작품 게시(FDH-183)가 <strong>업로드 대상 목록</strong>을 화면에 내리면서 반대 방향이 필요해졌고, 그 값은
   * 화면이 다시 이 파서에 넣을 수 있는 문자열이어야 한다.
   *
   * <p><strong>왕복이 항등이어야 한다.</strong> 파서가 앞뒤 공백을 접고 앞자리 0을 정규화하므로, 여기서도 그 정규 표기를 쓴다 — 두 방향이 갈리면 서버가
   * 낸 키를 서버가 거절하거나, 같은 뷰가 두 문자열로 불린다.
   */
  public String serialize() {
    return String.join(SEPARATOR, animeIdText(), boundaryText(), lang, blockType);
  }

  /** 작품 자리의 정규 표기 — 대상 키와 문자열로 대조하므로 앞자리 0 같은 표기 차이를 여기서 접는다. */
  public String animeIdText() {
    return Long.toString(animeId);
  }

  /** 경계 회차 자리의 정규 표기. */
  public String boundaryText() {
    return Integer.toString(boundaryN);
  }

  private static long positiveNumber(String part, String field, String raw) {
    long value;
    try {
      value = Long.parseLong(part.trim());
    } catch (NumberFormatException exception) {
      throw new IllegalArgumentException(
          "viewKey %s must be a positive integer: %s".formatted(field, raw), exception);
    }
    if (value < 1) {
      throw new IllegalArgumentException(
          "viewKey %s must be a positive integer: %s".formatted(field, raw));
    }
    return value;
  }

  private static String text(String part, String field, String raw) {
    if (part.isBlank()) {
      throw new IllegalArgumentException("viewKey %s is required: %s".formatted(field, raw));
    }
    return part.trim();
  }
}
