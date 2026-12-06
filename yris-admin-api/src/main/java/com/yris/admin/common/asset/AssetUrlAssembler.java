package com.yris.admin.common.asset;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 저장된 에셋 키에 배포 도메인을 붙여 완성 URL을 만든다.
 *
 * <p>저장하는 값이 키인 것은 도메인이 바뀌어도 저장된 행을 손대지 않기 위해서다 — 그래서 도메인은 데이터가 아니라 배포 설정값({@code
 * yris.asset.base-url})이고, 붙이는 일은 응답을 만드는 쪽이 한다.
 *
 * <p><strong>설정이 비어 있으면 주소를 만들지 않는다.</strong> 기본값을 지어내면 반쪽 주소가 응답에 실려, 링크는 서는데 눌러도 닿지 않는다. 화면은 주소
 * 없음을 «이미지 없음»으로 그린다.
 */
@Component
public class AssetUrlAssembler {

  private final String baseUrl;

  public AssetUrlAssembler(@Value("${yris.asset.base-url}") String baseUrl) {
    this.baseUrl = baseUrl;
  }

  /**
   * @param key 저장된 에셋 키. {@code null}·공백이면 주소도 없다
   * @return 완성 URL, 또는 키나 설정이 없으면 {@code null}
   */
  public String absoluteOrNull(String key) {
    if (key == null || key.isBlank() || baseUrl == null || baseUrl.isBlank()) {
      return null;
    }
    String base = baseUrl.strip();
    // 설정 표기 차이가 이중 슬래시로 새지 않는다 — CDN이 «//»를 다른 경로로 보는 순간 404가 된다.
    while (base.endsWith("/")) {
      base = base.substring(0, base.length() - 1);
    }
    return base + "/" + key.strip();
  }
}
