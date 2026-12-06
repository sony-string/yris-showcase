package com.yris.core.notify.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.text.Normalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 정규화 결정성 — 같은 이메일은 반드시 같은 문자열로 접힌다(SPEC-FDH-26-cowatch-teaser §3 케이스 3의 단위 층).
 *
 * <p>여기가 무너지면 {@code UNIQUE(purpose, email)}가 같은 이메일의 표기 변형을 서로 다른 행으로 받아들여 dedup·멱등이 통째로 무너진다 — 통합
 * 케이스 3·11이 DB까지 관통해 다시 확인한다.
 */
class EmailNormalizerTest {

  @Test
  @DisplayName("대소문자·앞뒤 공백 변형은 같은 정규화 문자열로 접힌다")
  void caseAndWhitespaceVariantsCollapse() {
    assertThat(EmailNormalizer.normalize(" User@Example.com "))
        .isEqualTo(EmailNormalizer.normalize("user@example.com"))
        .isEqualTo("user@example.com");
  }

  /**
   * NFC가 lowercase보다 먼저라는 순서 고정을 찍는다 — 결합 표기(NFD)와 단일 코드포인트 표기(NFC)가 한 형태로 접혀야 유니코드 이메일에서도 dedup이
   * 성립한다.
   */
  @Test
  @DisplayName("결합 문자 표기와 단일 코드포인트 표기는 같은 문자열로 접힌다")
  void unicodeFormsCollapseToNfc() {
    String nfd = Normalizer.normalize("Ä@example.com", Normalizer.Form.NFD);
    String nfc = Normalizer.normalize("ä@example.com", Normalizer.Form.NFC);

    assertThat(EmailNormalizer.normalize(nfd)).isEqualTo(EmailNormalizer.normalize(nfc));
  }

  /** {@code Locale.ROOT} 고정을 찍는다 — 기본 로케일이 무엇이든 결과가 같아야 장비 간 dedup이 갈리지 않는다. */
  @Test
  @DisplayName("소문자화는 기본 로케일에 반응하지 않는다")
  void lowercasingIsLocaleIndependent() {
    assertThat(EmailNormalizer.normalize("I@EXAMPLE.COM")).isEqualTo("i@example.com");
  }
}
