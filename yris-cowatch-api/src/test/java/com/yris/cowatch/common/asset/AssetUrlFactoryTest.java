package com.yris.cowatch.common.asset;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 커버 URL 조립 규칙.
 *
 * <p>Spring 컨텍스트를 띄우지 않는다 — 이 클래스가 하는 일은 문자열 조립이고, 배포 설정 바인딩({@code @NotBlank} 부팅 실패)은 다른 관심사다.
 *
 * <p>통합 테스트(방 스냅샷)는 "base가 붙어 응답에 실린다"만 찍는다. 어느 문자가 어떻게 인코딩되는지는 그 계층에서 보면 케이스마다 컨텍스트를 태워야 하므로 여기서
 * 본다.
 */
class AssetUrlFactoryTest {

  private static final String BASE = "https://cdn.test.example";

  private static AssetUrlFactory factoryWithBase(String baseUrl) {
    return new AssetUrlFactory(new AssetProperties(baseUrl));
  }

  @Test
  @DisplayName("base와 키를 슬래시 하나로 잇는다")
  void joinsBaseAndKey() {
    assertThat(factoryWithBase(BASE).absoluteUrl("covers/a.jpg"))
        .isEqualTo("https://cdn.test.example/covers/a.jpg");
  }

  /** 두 표기의 출처가 배포 설정과 저장값으로 갈려 있어 어느 쪽이 올지 이 코드가 정하지 못한다. */
  @Test
  @DisplayName("base 끝 슬래시와 키 앞 슬래시가 겹쳐도 슬래시는 하나다")
  void collapsesDuplicatedSlash() {
    assertThat(factoryWithBase("https://cdn.test.example/").absoluteUrl("/covers/a.jpg"))
        .isEqualTo("https://cdn.test.example/covers/a.jpg");
  }

  @Test
  @DisplayName("base 끝 슬래시만 있어도 슬래시는 하나다")
  void trimsTrailingSlashOfBase() {
    assertThat(factoryWithBase("https://cdn.test.example/").absoluteUrl("covers/a.jpg"))
        .isEqualTo("https://cdn.test.example/covers/a.jpg");
  }

  /** base만 남은 URL은 이미지가 아니라 CDN 루트를 가리켜, 깨진 이미지보다 진단이 어려운 응답이 된다. */
  @Test
  @DisplayName("키가 없으면 null을 그대로 돌려준다")
  void nullKeyStaysNull() {
    assertThat(factoryWithBase(BASE).absoluteUrl(null)).isNull();
  }

  /**
   * 키의 원천은 어드민 업로드라 이 서비스가 형식을 통제하지 못한다.
   *
   * <p>공백을 붙이기만 하면 그 결과는 URL이 아니다 — {@code <img src>}가 어떻게 다루는지는 클라이언트마다 갈리고, CDN 캐시 키도 함께 갈린다.
   */
  @Test
  @DisplayName("키의 공백을 퍼센트 인코딩한다")
  void encodesSpace() {
    assertThat(factoryWithBase(BASE).absoluteUrl("covers/my cover.jpg"))
        .isEqualTo("https://cdn.test.example/covers/my%20cover.jpg");
  }

  /** 한국어 파일명이 그대로 올라오는 경로가 실재한다 — 서비스가 en·ko 양쪽 저작을 받는다. */
  @Test
  @DisplayName("키의 비ASCII 문자를 UTF-8로 인코딩한다")
  void encodesNonAscii() {
    assertThat(factoryWithBase(BASE).absoluteUrl("covers/커버.jpg"))
        .isEqualTo("https://cdn.test.example/covers/%EC%BB%A4%EB%B2%84.jpg");
  }

  /**
   * 인코딩하지 않으면 <strong>URL이 잘리는</strong> 문자들.
   *
   * <p>{@code #} 뒤는 프래그먼트, {@code ?} 뒤는 쿼리로 해석돼 CDN에 도달하는 경로가 키와 달라진다. 공백과 달리 "깨진 이미지"가 아니라 "다른 것을
   * 요청"이 되므로 증상이 더 헷갈린다.
   */
  @Test
  @DisplayName("경로를 끊는 문자(#·?)를 인코딩한다")
  void encodesPathTerminators() {
    assertThat(factoryWithBase(BASE).absoluteUrl("covers/a#1?b.jpg"))
        .isEqualTo("https://cdn.test.example/covers/a%231%3Fb.jpg");
  }

  /** 인코딩이 경로 규칙이라는 것 — 디렉터리 구조를 인코딩해 없애면 CDN 경로가 통째로 달라진다. */
  @Test
  @DisplayName("키 안의 슬래시는 인코딩하지 않는다")
  void keepsPathSeparators() {
    assertThat(factoryWithBase(BASE).absoluteUrl("a/b/c/d.jpg"))
        .isEqualTo("https://cdn.test.example/a/b/c/d.jpg");
  }
}
