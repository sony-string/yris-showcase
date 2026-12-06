package com.yris.core.common.observability;

import java.time.Instant;
import java.util.Map;

/**
 * LLM 호출 한 번 — Langfuse의 generation 관측 하나이자, 그것만 담은 트레이스 하나다.
 *
 * <p>모양은 chatbot-api 기록기의 generation({@code app/episode_recall/trace.py} —
 * 이름·입력·출력·모델·토큰·시작/끝·수준·상태 문구·메타)을 그대로 옮겼다. 그쪽 메타 키가 camelCase({@code promptHash})라 여기서도 그렇게 쓴다.
 *
 * @param traceName 트레이스 이름 — 기능 이름(예: chatbot-api {@code episode-recall})
 * @param name 관측 이름 — {@code <기능>:<단계>}(예: chatbot-api {@code recall:topic})
 * @param userId Langfuse {@code userId}. 대외 식별자({@code users.uid})만 싣는다 — 내부 PK는 싣지 않는다. 없으면 {@code
 *     null}
 * @param model 모델 이름
 * @param input 모델에 넘긴 것. 문자열은 그대로, 그 밖은 JSON으로 실린다
 * @param output 모델이 돌려준 것과 그 해석. 싣는 방식은 {@code input}과 같다
 * @param usage 토큰 수. 응답에 없으면 {@code null} — 0으로 꾸며 싣지 않는다
 * @param start 호출 시작
 * @param end 호출 끝(응답을 해석한 뒤)
 * @param level Langfuse 관측 수준
 * @param statusMessage 수준 옆에 보일 짧은 문구 — 닫힌 어휘(원인 종류)만 싣는다. 없으면 {@code null}
 * @param metadata 걸러 볼 값. 값이 {@code null}인 항목은 싣지 않는다
 */
public record LangfuseGeneration(
    String traceName,
    String name,
    String userId,
    String model,
    Object input,
    Object output,
    Usage usage,
    Instant start,
    Instant end,
    Level level,
    String statusMessage,
    Map<String, ?> metadata) {

  /** Langfuse 관측 수준 — 그쪽 어휘 그대로다. */
  public enum Level {
    DEFAULT,
    WARNING,
    ERROR
  }

  /**
   * 토큰 수 — Langfuse {@code usage_details}의 {@code input}·{@code output}·{@code total}. 비어 있는 칸은 싣지
   * 않는다.
   *
   * <p>모두 비면 기록하지 않는다. 그럴 때는 {@code usage} 자체를 {@code null}로 둔다.
   */
  public record Usage(Long input, Long output, Long total) {}
}
