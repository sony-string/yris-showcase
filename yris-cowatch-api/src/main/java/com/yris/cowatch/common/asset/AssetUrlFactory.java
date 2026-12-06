package com.yris.cowatch.common.asset;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

/**
 * 저장된 S3 키를 클라이언트가 그대로 그릴 수 있는 절대 주소로 조립한다 — core의 같은 이름 클래스와 같은 규칙이다. 방 스냅샷과 로비 응답이 함께 쓴다.
 *
 * <p>base 끝 슬래시와 키 앞 슬래시를 함께 정리해 슬래시 하나로 잇는다. 둘 다 배포 설정·저장값에서 오는 값이라 어느 쪽 표기가 올지 이 코드가 정할 수 없고,
 * 정리하지 않으면 {@code https://cdn//covers/a.jpg} 같은 주소가 CDN 캐시 키를 갈라 놓는다.
 *
 * <p><strong>키는 인코딩해서 붙인다.</strong> 키의 원천은 어드민 업로드라 형식을 이 서버가 통제하지 못한다 — 공백·한글·{@code #}·{@code ?}가
 * 든 키를 붙이기만 하면 주소가 아니다({@code #}·{@code ?}부터 뒤가 프래그먼트·쿼리로 잘린다).
 */
@Component
@EnableConfigurationProperties(AssetProperties.class)
public class AssetUrlFactory {

  private final String baseUrl;

  public AssetUrlFactory(AssetProperties properties) {
    this.baseUrl = trimTrailingSlash(properties.baseUrl());
  }

  /**
   * 에셋 키의 절대 주소.
   *
   * <p>인코딩은 경로 규칙이다({@link UriUtils#encodePath}) — 슬래시는 보존되고 경로에 허용되지 않는 문자만 퍼센트 인코딩된다. 전제는 저장값이 원문
   * 키라는 것이다: 이미 인코딩된 키를 저장하면 {@code %}가 다시 인코딩돼 이중 인코딩이 된다.
   *
   * @param assetKey S3 키
   * @return 키가 null이면 null 그대로 — base만 남은 주소는 이미지가 아니라 CDN 루트를 가리킨다
   */
  public String absoluteUrl(String assetKey) {
    if (assetKey == null) {
      return null;
    }
    return baseUrl + "/" + UriUtils.encodePath(trimLeadingSlash(assetKey), StandardCharsets.UTF_8);
  }

  private static String trimTrailingSlash(String value) {
    return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
  }

  private static String trimLeadingSlash(String value) {
    return value.startsWith("/") ? value.substring(1) : value;
  }
}
