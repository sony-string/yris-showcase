package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.Map;

/** TVING 웹 공개 설정(T1) — 화면이 확장 요청에 싣는다(LD-15). */
public record TvingConfigResult(String apiKey, Map<String, String> fixedParams) {

  public TvingConfigResult {
    fixedParams = Map.copyOf(fixedParams);
  }
}
