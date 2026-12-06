package com.yris.cowatch.chat.service;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * 채팅 본문을 저장·방송할 형태로 정규화하고 빈 메시지·길이 초과를 판정한다.
 *
 * <p>순서가 결과를 바꾸므로 순서 자체가 규약이다 — 금지 문자 제거 → NFC → 공백 합치기 → 앞뒤 공백 제거 → 빈 판정 → 길이 판정. 익스텐션·테스트 클라이언트의
 * 사전 판정도 같은 순서를 따른다(정본 {@code yris-docs/story/fdh-237-실시간-채팅/chat-api-채팅-서버/spec.md}).
 *
 * <p>금지 문자는 공백으로 바꾸지 않고 지운다 — 개행을 공백으로 바꾸면 한 줄 채팅에 없던 띄어쓰기가 생긴다. ZWJ·ZWNJ는 결합 이모지를 깨지 않으려고 남기고, 대신
 * 빈 판정에서 보이지 않는 글자로 친다. {@code <}·{@code &} 같은 글자는 그대로 둔다 — 이스케이프는 그리는 쪽(클라이언트) 몫이다.
 */
public final class ChatTextNormalizer {

  /** 정규화한 본문의 최대 코드포인트 수. 결합 이모지는 구성 코드포인트 수만큼 센다. */
  public static final int MAX_CODE_POINTS = 200;

  private static final Pattern WHITE_SPACE_RUN = Pattern.compile("\\p{IsWhite_Space}+");

  private static final int ZWNJ = 0x200C;
  private static final int ZWJ = 0x200D;

  private ChatTextNormalizer() {}

  /**
   * 본문을 정규화한다.
   *
   * @param raw 클라이언트가 보낸 {@code text} 값
   * @return 저장·방송할 본문
   * @throws ChatException 보이는 글자가 없으면 {@link ChatErrorCode#EMPTY}, 200 코드포인트를 넘으면 {@link
   *     ChatErrorCode#TOO_LONG}
   */
  public static String normalize(String raw) {
    StringBuilder kept = new StringBuilder(raw.length());
    raw.codePoints().filter(cp -> !isForbidden(cp)).forEach(kept::appendCodePoint);
    String text = Normalizer.normalize(kept, Normalizer.Form.NFC);
    text = WHITE_SPACE_RUN.matcher(text).replaceAll(" ").strip();

    if (text.codePoints().allMatch(cp -> cp == ' ' || cp == ZWJ || cp == ZWNJ)) {
      throw new ChatException(ChatErrorCode.EMPTY);
    }
    if (text.codePointCount(0, text.length()) > MAX_CODE_POINTS) {
      throw new ChatException(ChatErrorCode.TOO_LONG);
    }
    return text;
  }

  /** 제어 문자, 줄·문단 구분자, 제로폭 문자(ZWJ·ZWNJ 제외), 양방향 제어 문자. */
  private static boolean isForbidden(int cp) {
    return Character.getType(cp) == Character.CONTROL
        || cp == 0x2028
        || cp == 0x2029
        || cp == 0x200B
        || cp == 0x2060
        || cp == 0xFEFF
        || cp == 0x180E
        || cp == 0x200E
        || cp == 0x200F
        || cp == 0x061C
        || (cp >= 0x202A && cp <= 0x202E)
        || (cp >= 0x2066 && cp <= 0x2069);
  }
}
