package com.yris.admin.activity.service;

import java.util.Arrays;
import java.util.Optional;

/**
 * 상태 전이의 갈래 4개 — 화면 칩과 조회 조건의 대응(ARCH-FDH-144 §4 표 · SPEC-FDH-144-transitions §3).
 *
 * <p>갈래는 서로 겹칠 수 있는 질문이지 행을 나누는 칸이 아니다 — 「게시」 행은 대개 승격 워커가 찍어 「파이프라인 자동」에도 든다. 두 축(행위자 종류·원인 코드) 중
 * 하나만 세우고 나머지는 비워 «안 건다»로 넘긴다.
 */
public enum TransitionGroup {
  /** 사람 판정만 — 행위자 열이 {@code pipeline}이 아닌 행. */
  HUMAN("human", ActorKind.HUMAN, ""),
  /** 게시 — 원인 코드 {@code publish}. */
  PUBLISH("publish", ActorKind.ANY, "publish"),
  /** 롤백만 — 원인 코드 {@code rollback}. */
  ROLLBACK("rollback", ActorKind.ANY, "rollback"),
  /** 파이프라인 자동 — 행위자 열이 {@code pipeline}인 행. */
  PIPELINE("pipeline", ActorKind.PIPELINE, "");

  /** 조회가 받는 행위자 종류 — 값은 SQL 조각이 그대로 비교하는 문자열이다. */
  public enum ActorKind {
    ANY(""),
    HUMAN("human"),
    PIPELINE("pipeline");

    private final String sqlValue;

    ActorKind(String sqlValue) {
      this.sqlValue = sqlValue;
    }

    public String sqlValue() {
      return sqlValue;
    }
  }

  private final String slug;
  private final ActorKind actorKind;
  private final String cause;

  TransitionGroup(String slug, ActorKind actorKind, String cause) {
    this.slug = slug;
    this.actorKind = actorKind;
    this.cause = cause;
  }

  public String slug() {
    return slug;
  }

  public ActorKind actorKind() {
    return actorKind;
  }

  /** 원인 코드 조건. 빈 문자열이면 걸지 않는다. */
  public String cause() {
    return cause;
  }

  public static Optional<TransitionGroup> fromSlug(String slug) {
    return Arrays.stream(values()).filter(group -> group.slug.equals(slug)).findFirst();
  }
}
