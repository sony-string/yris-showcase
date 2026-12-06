package com.yris.core.common.asset;

import java.nio.charset.StandardCharsets;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

/**
 * 저장된 S3 키를 클라이언트가 그대로 렌더할 수 있는 절대 URL로 조립한다.
 *
 * <p>조립 지점을 서버 한 곳으로 모으는 것이 이 클래스의 존재 이유다 — FE는 prepend 없이 {@code <img src={coverAssetUrl}>}로 쓴다.
 *
 * <p>base 끝 슬래시와 키 앞 슬래시를 함께 정리한다. 둘 다 배포 설정·저장값에서 오는 값이라 어느 쪽 표기가 올지 이 코드가 정할 수 없고, 정리하지 않으면
 * {@code https://cdn//covers/a.jpg} 같은 URL이 CDN 캐시 키를 갈라 놓는다.
 *
 * <p><strong>키는 인코딩해서 붙인다.</strong> 키의 원천은 어드민 업로드라 이 서비스가 형식을 통제하지 못한다 — 공백·한글·{@code #}·{@code
 * ?}가 든 키가 오면 붙이기만 한 결과는 URL이 아니다({@code #}·{@code ?}부터 뒤가 프래그먼트·쿼리로 잘린다). 조립 규칙을 서버 한 곳으로 모은다는 이
 * 클래스의 목적은 그 절반(base 접두)만으로는 달성되지 않는다.
 */
@Component
public class AssetUrlFactory {

  private final String baseUrl;

  public AssetUrlFactory(AssetProperties properties) {
    this.baseUrl = trimTrailingSlash(properties.baseUrl());
  }

  /**
   * 에셋 키의 절대 URL. 키가 없으면 {@code null}을 그대로 돌려준다 — base만 남은 URL은 이미지가 아니라 CDN 루트를 가리켜, 깨진 이미지보다 진단이
   * 어려운 응답이 된다.
   *
   * <p>인코딩은 <strong>경로</strong> 규칙이다({@link UriUtils#encodePath}) — 슬래시는 보존되므로 키의 디렉터리 구조가 살아남고,
   * 경로에 허용되지 않는 문자만 퍼센트 인코딩된다. 전제는 저장값이 <strong>원문 키</strong>라는 것이다: 이미 인코딩된 키를 저장하면 {@code %}가 다시
   * {@code %25}로 인코딩돼 이중 인코딩이 된다. 어드민이 원문을 저장하는 규약이 깨지면 여기가 아니라 그 규약을 고쳐야 한다.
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
