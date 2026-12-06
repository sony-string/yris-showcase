package com.yris.admin.common.config;

import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * TVING 웹 공개 설정(SPEC-FDH-409-admin §3.7, LD-15) — 서버는 TVING을 부르지 않고(SD-10) 이 값을 화면에 내준다(T1).
 *
 * <p>화면이 어드민 확장의 TVING 요청에 실어 넘긴다. 값이 바뀌면 yaml만 바꿔 재기동한다 — 확장 재설치가 없다. 주소는 두지 않는다(NFR-1, 주소 상수는 확장에
 * 있다).
 *
 * <p>고정 코드값({@code fixedParams})은 yaml에서만 바꾼다 — 환경 변수로 맵 키를 덮으면 대소문자가 남지 않을 수 있다.
 *
 * @param apiKey TVING 웹이 공개로 쓰는 {@code apiKey}
 * @param fixedParams TVING API 요청마다 붙는 고정 코드값(이름 → 값). 비어 있을 수 있다
 */
@ConfigurationProperties("yris.provider.tving")
public record TvingProviderProperties(String apiKey, Map<String, String> fixedParams) {

  public TvingProviderProperties {
    apiKey = apiKey == null ? "" : apiKey;
    fixedParams = fixedParams == null ? Map.of() : Map.copyOf(fixedParams);
  }
}
