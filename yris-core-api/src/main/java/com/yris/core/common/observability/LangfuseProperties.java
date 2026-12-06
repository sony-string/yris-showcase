package com.yris.core.common.observability;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Langfuse 기록 설정 — LLM 호출 하나를 Langfuse 트레이스 하나로 보낸다({@link LangfuseExporter}).
 *
 * <p>켜는 값은 로컬 프로필 설정에만 있다. 기본·운영 설정은 {@code enabled=false}라 운영 환경에 키가 있어도 보내지 않는다.
 *
 * <p>환경 변수 이름은 AI 레포와 같다 — {@code LANGFUSE_BASE_URL}·{@code LANGFUSE_PUBLIC_KEY}·{@code
 * LANGFUSE_SECRET_KEY}(yris-chatbot-api {@code app/episode_recall/settings.py}·yris-guide-generator
 * {@code observability/langfuse.py}). 켜져 있어도 키 둘 중 하나가 비면 꺼진 채로 뜬다 — 키 없이도 로컬 기동이 돼야 하기 때문이다. 빈 값으로
 * export 된 키도 비어 있는 것으로 본다.
 *
 * @param enabled 켜짐 스위치. 기본 {@code false}
 * @param baseUrl Langfuse 오리진. 기본 {@code https://jp.cloud.langfuse.com} — 팀 프로젝트가 있는
 *     리전이다(yris-infra {@code LANGFUSE_BASE_URL}과 같은 값)
 * @param publicKey 프로젝트 공개 키
 * @param secretKey 프로젝트 비밀 키. 로그에 남기지 않는다
 * @param timeout 전송 한 번의 제한 시간. 기본 5초 — chatbot-api 반출 상한({@code YRIS_TRACE_TIMEOUT_S})과 같은 값이다
 */
@ConfigurationProperties(prefix = "yris.observability.langfuse")
public record LangfuseProperties(
    boolean enabled, String baseUrl, String publicKey, String secretKey, Duration timeout) {

  static final String DEFAULT_BASE_URL = "https://jp.cloud.langfuse.com";
  static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

  /** 설정이 통째로 비어도 부팅은 되어야 한다 — 빈 칸은 기본값으로 채운다. */
  public LangfuseProperties {
    baseUrl = StringUtils.hasText(baseUrl) ? baseUrl.strip() : DEFAULT_BASE_URL;
    publicKey = publicKey == null ? "" : publicKey.strip();
    secretKey = secretKey == null ? "" : secretKey.strip();
    timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
  }

  boolean hasKeys() {
    return !publicKey.isEmpty() && !secretKey.isEmpty();
  }

  /** 레코드 기본 {@code toString}은 키를 그대로 찍는다 — 설정 덤프·예외 메시지로 새지 않게 가린다. */
  @Override
  public String toString() {
    return "LangfuseProperties[enabled=%s, baseUrl=%s, publicKey=%s, secretKey=%s, timeout=%s]"
        .formatted(
            enabled,
            baseUrl,
            publicKey.isEmpty() ? "" : "****",
            secretKey.isEmpty() ? "" : "****",
            timeout);
  }
}
