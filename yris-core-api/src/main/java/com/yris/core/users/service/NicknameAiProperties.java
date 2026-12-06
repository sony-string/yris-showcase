package com.yris.core.users.service;

import java.math.BigDecimal;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * 닉네임 AI 판정(OpenAI Decisions API) 설정 — {@code enabled}가 닉네임 판정 스위치 하나다.
 *
 * <p>스위치는 AI 판정만이 아니라 12시간 제한과 거절 시도 한도도 함께 켜고 끈다(ARCH-FDH-327 LD-11). 꺼져 있으면 문자 검사와 금칙어·예약어 판정만
 * 돈다. 기본·운영 설정은 꺼짐이고, 운영은 처리방침·약관 시행 뒤 환경 변수 {@code YRIS_USERS_NICKNAME_AI_ENABLED}로 켠다(LD-9). 로컬
 * 실행은 키가 있을 때만 켠다({@code TestYrisCoreApplication}).
 *
 * <p>키는 환경 변수 {@code OPENAI_API_KEY}에서 온다. <b>켜져 있는데 키가 비면 기동하지 않는다</b> — 켠 배포가 키 배선을 빠뜨리면 AI 층 없이
 * 조용히 도는 대신 배포가 롤백된다. 빈 값으로 export 된 키·공백뿐인 키도 비어 있는 것으로 본다. 그래서 켜짐이면 언제나 키가 있다.
 *
 * <p>거절 시도 한도·기록 삭제 잡의 설정은 같은 접두 아래 따로 묶는다({@link NicknameAttemptLimitProperties}·{@link
 * NicknameAiTracePurgeProperties}).
 *
 * @param enabled 닉네임 판정 스위치. 기본 {@code false}
 * @param apiKey Bearer 키. 로그에 남기지 않는다
 * @param baseUrl API 오리진. 기본 {@code https://api.openai.com} — 통합 테스트가 스텁 서버로 바꾼다
 * @param threshold 차단 기준 확률의 설정값. 질문별 기준값({@link NicknameAiThresholds} — 어드민이 고치는 Redis 값)을 읽지 못하고
 *     그 칸의 마지막 값도 없을 때 쓴다. 0~1, 끝자리 0을 지운 뒤 소수 둘째 자리까지(Redis 칸과 같은 규칙). 기본값은 [비공개] — admin-api {@code
 *     yris.admin.nickname-ai.default-threshold}와 함께 바꾼다
 * @param timeout 판정 한 번 전체(연결·응답 헤더·본문)의 상한. 넘으면 판정 실패(503)다. 기본 5초(LD-1)
 */
@ConfigurationProperties(prefix = "yris.users.nickname-ai")
public record NicknameAiProperties(
    boolean enabled, String apiKey, String baseUrl, Double threshold, Duration timeout) {

  static final String DEFAULT_BASE_URL = "https://api.openai.com";
  static final double DEFAULT_THRESHOLD = 0; // [비공개] 운영 값은 공개 저장소에서 제외
  static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(5);

  /**
   * 설정이 통째로 비어도 부팅은 되어야 한다 — 빈 칸은 기본값으로 채운다.
   *
   * <p>켜져 있는데 키가 비면 부팅을 깨뜨린다(LD-9). 기준값이 0~1 밖이거나 소수 둘째 자리보다 잘아도 깨뜨린다 — 1을 넘기면 모든 이름이 통과하고 0 아래면 모든
   * 이름이 막히는데, 둘 다 첫 요청이 아니라 기동에서 드러나야 한다. 자릿수는 Redis 칸을 읽는 규칙과 같다({@link
   * NicknameAiThresholds#acceptable}) — 물러설 값이 Redis에 적을 수 없는 값이면 어드민 화면과 판정이 갈린다.
   */
  public NicknameAiProperties {
    apiKey = apiKey == null ? "" : apiKey.strip();
    baseUrl = StringUtils.hasText(baseUrl) ? baseUrl.strip() : DEFAULT_BASE_URL;
    threshold = threshold == null ? DEFAULT_THRESHOLD : threshold;
    timeout = timeout == null ? DEFAULT_TIMEOUT : timeout;
    if (enabled && apiKey.isEmpty()) {
      throw new IllegalArgumentException(
          "yris.users.nickname-ai.enabled=true인데 OPENAI_API_KEY가 비어 있습니다. 키를 배선하거나 스위치를 끄세요.");
    }
    if (!NicknameAiThresholds.acceptable(BigDecimal.valueOf(threshold))) {
      throw new IllegalArgumentException(
          "yris.users.nickname-ai.threshold는 0~1, 소수 %d째 자리까지여야 합니다: %s"
              .formatted(NicknameAiThresholds.THRESHOLD_DECIMALS, threshold));
    }
  }

  /** 꺼진 빈 설정 — 단위 테스트가 빈 설정의 모양을 직접 만들 때 쓴다. */
  static NicknameAiProperties disabled() {
    return new NicknameAiProperties(false, null, null, null, null);
  }

  boolean hasApiKey() {
    return !apiKey.isEmpty();
  }

  /** 레코드 기본 {@code toString}은 키를 그대로 찍는다 — 설정 덤프·예외 메시지로 새지 않게 가린다. */
  @Override
  public String toString() {
    return "NicknameAiProperties[enabled=%s, apiKey=%s, baseUrl=%s, threshold=%s, timeout=%s]"
        .formatted(enabled, hasApiKey() ? "****" : "", baseUrl, threshold, timeout);
  }
}
