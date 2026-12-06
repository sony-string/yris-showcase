package com.yris.core.notify.service;

import java.text.Normalizer;
import java.util.Locale;

/**
 * 이메일 정규화 — dedup 결정성의 소유자.
 *
 * <p>같은 이메일은 반드시 같은 문자열로 접혀야 {@code UNIQUE(purpose, email)}가 중복을 흡수한다. 그래서 규칙이 셋이고 <strong>순서가
 * 고정</strong>이다(SPEC-FDH-26-cowatch-teaser §3 — ARCH §6 LD-14는 3종만 정하고 순서는 SPEC 소유 상세):
 *
 * <ol>
 *   <li>{@code trim} — 앞뒤 공백은 입력 실수이지 주소의 일부가 아니다.
 *   <li>{@code NFC} — 같은 글자의 결합/단일 코드포인트 표기를 한 형태로 접는다. lowercase보다 먼저다 — 유니코드 정규화가 끝난 형태에 소문자화를
 *       적용해야 두 경로의 결과가 갈리지 않는다.
 *   <li>{@code lowercase(Locale.ROOT)} — 기본 로케일에 반응하면 같은 입력이 장비마다 다른 문자열이 된다(터키어 {@code I} 문제).
 * </ol>
 *
 * <p>provider canonicalization(gmail 점 제거 등)은 미채택 — 주소 체계별 규칙을 서버가 추측하는 순간 오식별이 생긴다.
 */
final class EmailNormalizer {

  private EmailNormalizer() {}

  static String normalize(String email) {
    return Normalizer.normalize(email.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
  }
}
