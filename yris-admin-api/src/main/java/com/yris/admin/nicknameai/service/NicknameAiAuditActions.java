package com.yris.admin.nicknameai.service;

/**
 * 닉네임 AI 설정의 기록 어휘 — {@code MemberAuditActions} 선례.
 *
 * <p>대상이 표의 행이 아니라 Redis 해시 하나라 {@code target_id}는 비우고 {@code target_label}은 고정 문구다(큐레이션 「게시 구성」
 * 반영과 같다). {@code target_type}을 기준값보다 넓게 잡은 것은 판정 설정(기준값·거절 시도 한도)을 한 종류로 모아 읽게 하려는 것이다 — 둘은 동사로
 * 갈린다.
 */
public final class NicknameAiAuditActions {

  public static final String TARGET_TYPE = "nickname_ai";

  /** 기준값 변경의 대상 표지 — 바꾼 것이 무엇인지 사람이 읽는 이름이다. */
  public static final String THRESHOLDS_TARGET_LABEL = "닉네임 AI 기준값";

  /** 거절 시도 한도 변경의 대상 표지. */
  public static final String ATTEMPT_LIMIT_TARGET_LABEL = "닉네임 거절 시도 한도";

  /**
   * 질문별 차단 기준값 변경 한 번 — {@code detail}에 세 질문 각각의 {@code from}·{@code to}·{@code fromDefault}.
   *
   * <p>{@code from}은 그때 실제로 적용되던 값이다. Redis 에 없던(또는 깨진) 칸은 기본값이 적용됐으므로 그 값을 쓰고 {@code fromDefault}를
   * 참으로 둔다 — 기본값 설정이 나중에 바뀌어도 그때 무엇이 적용됐는지 이 줄만으로 읽힌다. 같은 값으로 다시 저장해도 한 줄 남긴다(저장 시각·저장한 사람이 바뀐다).
   */
  public static final String ACTION_THRESHOLDS_UPDATE = "nickname_ai.thresholds_update";

  /**
   * 거절 시도 한도 변경 한 번 — {@code detail}에 {@code maxRejections}·{@code windowMinutes} 순서로 각각 {@code
   * from}·{@code to}·{@code fromDefault}(값은 JSON 정수). {@code from}의 규칙은 기준값과 같다.
   */
  public static final String ACTION_ATTEMPT_LIMIT_UPDATE = "nickname_ai.attempt_limit_update";

  private NicknameAiAuditActions() {}
}
