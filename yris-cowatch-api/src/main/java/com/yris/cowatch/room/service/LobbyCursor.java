package com.yris.cowatch.room.service;

import com.yris.cowatch.common.exception.InvalidRequestException;
import com.yris.cowatch.common.room.RoomVisibility;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로비 커서 — 다음 페이지를 시작할 집합 점수와 조건 요약을 담은 불투명 문자열.
 *
 * <p>모양은 {@code base64url({"s": 점수, "q": 조건 요약 8자})}(패딩 없음)이다. 조건 요약은 기본값을 적용한 조건의 해시라, 같은 조건을 다른
 * 표면으로 보내도(정렬 생략↔명시, 띄어쓰기만 다른 검색어) 커서가 이어지고 조건이 바뀌면 400이다. 검색어 원문은 담지 않는다. 앞머리 {@code c1}은 커서 형식
 * 표시다 — 모양을 바꾸면 {@code c2}로 올려 옛 커서를 조건 불일치로 돌려보낸다.
 *
 * <p>풀 때는 트리로 읽는다 — 레코드로 바로 읽으면 기본 설정이 {@code "123"}·{@code 1.5}를 숫자로 바꿔 받아 버린다.
 */
final class LobbyCursor {

  private static final String FORMAT = "c1";
  private static final Pattern DIGEST = Pattern.compile("[0-9a-f]{8}");
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

  private LobbyCursor() {}

  /**
   * 조건 요약 — 기본값을 적용한 조건의 SHA-256 앞 8자(16진).
   *
   * @param normalizedQuery 정규화한 검색어. 검색이 없으면 빈 문자열
   */
  static String digest(
      LobbySort sort, RoomVisibility visibility, Long cowatchTitleId, String normalizedQuery) {
    String source =
        String.join(
            "|",
            FORMAT,
            sort.apiValue(),
            visibility == null ? "" : visibility.name(),
            cowatchTitleId == null ? "" : Long.toString(cowatchTitleId),
            normalizedQuery);
    return HexFormat.of().formatHex(sha256(source)).substring(0, 8);
  }

  static String encode(JsonMapper json, long score, String digest) {
    String body = json.writeValueAsString(json.createObjectNode().put("s", score).put("q", digest));
    return ENCODER.encodeToString(body.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 커서를 풀어 점수를 꺼낸다.
   *
   * @throws InvalidRequestException 풀 수 없거나 모양이 틀리거나 조건 요약이 지금 조건과 다를 때
   */
  static long decode(JsonMapper json, String cursor, String expectedDigest) {
    JsonNode node;
    try {
      node = json.readTree(new String(DECODER.decode(cursor), StandardCharsets.UTF_8));
    } catch (RuntimeException e) {
      throw new InvalidRequestException();
    }
    if (node == null || !node.isObject()) {
      throw new InvalidRequestException();
    }
    JsonNode score = node.get("s");
    JsonNode digest = node.get("q");
    if (score == null
        || !score.isIntegralNumber()
        || !score.canConvertToLong()
        || digest == null
        || !digest.isString()
        || !DIGEST.matcher(digest.asString()).matches()
        || !digest.asString().equals(expectedDigest)) {
      throw new InvalidRequestException();
    }
    return score.longValue();
  }

  private static byte[] sha256(String source) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by every Java platform", e);
    }
  }
}
