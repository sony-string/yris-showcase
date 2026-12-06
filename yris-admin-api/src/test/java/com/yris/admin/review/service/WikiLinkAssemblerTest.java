package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * 근거의 위키 주소 — 호스트는 파이프라인 수집과 같은 규칙으로 벗기고, 제목은 위키 주소 표기로 싼다.
 *
 * <p>규칙이 갈리면 화면이 연 링크가 파이프라인이 읽은 위키와 다른 곳을 가리킨다.
 */
class WikiLinkAssemblerTest {

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    "attackontitan.fandom.com, attackontitan.fandom.com",
    "https://AttackOnTitan.Fandom.com/wiki/Main_Page, attackontitan.fandom.com",
    "http://user:pw@wiki.example.org:8080/x?y#z, wiki.example.org",
    "'  chainsawman.fandom.com/  ', chainsawman.fandom.com"
  })
  @DisplayName("등록 진입점의 전체 주소에서도 호스트만 남긴다")
  void normalizesHost(String entrypoint, String host) {
    assertThat(WikiLinkAssembler.normalize(entrypoint)).isEqualTo(host);
  }

  @Test
  @DisplayName("호스트를 얻지 못하면 null이다")
  void emptyHostIsNull() {
    assertThat(WikiLinkAssembler.normalize(null)).isNull();
    assertThat(WikiLinkAssembler.normalize("https://")).isNull();
    assertThat(WikiLinkAssembler.normalize("  ")).isNull();
  }

  @Test
  @DisplayName("회차 페이지 — 공백은 밑줄, 한글은 퍼센트 인코딩, / 와 : 은 그대로")
  void encodesTitle() {
    assertThat(WikiLinkAssembler.currentUrl("w.example.org", "Episode 5: To You/Part 2"))
        .isEqualTo("https://w.example.org/wiki/Episode_5:_To_You/Part_2");
    assertThat(WikiLinkAssembler.currentUrl("w.example.org", "진격의 거인"))
        .isEqualTo("https://w.example.org/wiki/%EC%A7%84%EA%B2%A9%EC%9D%98_%EA%B1%B0%EC%9D%B8");
    assertThat(WikiLinkAssembler.currentUrl(null, "T")).isNull();
    assertThat(WikiLinkAssembler.currentUrl("w.example.org", " ")).isNull();
  }

  @Test
  @DisplayName("추출 당시 판 — 양의 정수 개정 번호만, r0·빈 값·0은 주소가 없다")
  void recordedRevisionOnlyWhenPositive() {
    assertThat(WikiLinkAssembler.recordedUrl("w.example.org", "12345"))
        .isEqualTo("https://w.example.org/index.php?oldid=12345");
    assertThat(WikiLinkAssembler.recordedUrl("w.example.org", "r0")).isNull();
    assertThat(WikiLinkAssembler.recordedUrl("w.example.org", "0")).isNull();
    assertThat(WikiLinkAssembler.recordedUrl("w.example.org", "")).isNull();
    assertThat(WikiLinkAssembler.recordedUrl(null, "12345")).isNull();
  }
}
