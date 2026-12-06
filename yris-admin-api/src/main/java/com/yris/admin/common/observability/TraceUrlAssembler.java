package com.yris.admin.common.observability;

import org.springframework.stereotype.Service;

/**
 * 관측 도구 트레이스로 바로 여는 <strong>완성 주소</strong>를 만든다.
 *
 * <p>조립을 서버가 끝내는 것이 규율이다. 식별자만 내려 주고 화면이 base를 붙이면 그 base가 클라이언트 설정으로 새고, 주소가 바뀔 때 고칠 자리가 화면 수만큼
 * 늘어난다 — 에셋 주소를 서버가 완성해 내리는 것과 같은 판단이다.
 *
 * <p><strong>만들 수 없으면 만들지 않는다.</strong> 트레이스 식별자가 없는 잡이 있고(관측을 붙이기 전에 돈 잡), base가 주입되지 않은 배포가 있다. 둘
 * 중 하나라도 비면 «주소 없음»을 그대로 나른다 — 반쪽짜리 주소를 만들면 화면에 링크는 서는데 눌러도 아무 데도 닿지 않는다.
 *
 * <p>공용 자리에 사는 것은 조립 규칙을 아는 곳이 하나여야 하기 때문이다. 작품 개요 탭(실행 이력·히어로)과 블록 검수(상세의 산출 런)가 같은 주소를 낸다 — 도메인마다
 * 조립기를 두면 base 처리나 경로가 한쪽만 바뀌어 같은 실행이 두 화면에서 다른 주소로 열린다.
 */
@Service
public class TraceUrlAssembler {

  /** 관측 도구의 트레이스 화면 경로 — base 뒤에 이 경로와 식별자가 붙는다. */
  private static final String TRACE_PATH = "/trace/";

  private final ObservabilityProperties observabilityProperties;

  public TraceUrlAssembler(ObservabilityProperties observabilityProperties) {
    this.observabilityProperties = observabilityProperties;
  }

  /**
   * 트레이스 주소 하나.
   *
   * @param traceId 실행 관측 트레이스 식별자
   * @return 완성 주소. 식별자가 없거나 이 배포에 관측 도구 주소가 없으면 {@code null}
   */
  public String assemble(String traceId) {
    if (traceId == null || traceId.isBlank()) {
      return null;
    }
    String baseUrl = observabilityProperties.langfuseBaseUrl();
    if (baseUrl == null || baseUrl.isBlank()) {
      return null;
    }
    return trimTrailingSlash(baseUrl.trim()) + TRACE_PATH + traceId.trim();
  }

  /** base가 슬래시로 끝나든 아니든 같은 주소가 나오게 한다 — 설정 표기 차이가 이중 슬래시로 새지 않는다. */
  private static String trimTrailingSlash(String baseUrl) {
    int end = baseUrl.length();
    while (end > 0 && baseUrl.charAt(end - 1) == '/') {
      end--;
    }
    return baseUrl.substring(0, end);
  }
}
