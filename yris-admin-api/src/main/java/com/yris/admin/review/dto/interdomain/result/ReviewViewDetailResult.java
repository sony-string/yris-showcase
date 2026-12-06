package com.yris.admin.review.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 검수 상세 — 판정 재료 전부.
 *
 * <p>계약 열을 응답 필드로 옮기는 번역 규칙의 산출이다. 값을 가공하지 않는다 — 어긋난 것만 그리는 표시는 화면 몫이다. 결손 규칙(키 부재·{@code null}·빈
 * 목록·빈 문자열)의 정본은 {@code yris-docs/story/fdh-138-어드민-블록-검수/fdh-167-블록-검수-백엔드/spec.md}의 대응표다.
 *
 * @param status 뷰 상태
 * @param payload 게시본 봉투째
 * @param payloadLen 본문 문자 수
 * @param signals 위험 신호 6종
 * @param reasons 켜진 신호의 사유 — 기록이 없는 축은 {@code null}
 * @param quality 자동 심판의 판정
 * @param sourceQuality 원어 형제 판의 판정 — 원어 행은 {@code null}
 * @param sourceStatus 원어 형제 활성 판의 상태 — 원어 행·형제 부재는 {@code null}
 * @param hallucination 환각 자문 — 기록이 없으면 {@code null}
 * @param maskTokenCount 게시본에 남은 마스킹 토큰 수
 * @param maskedSurfaces 마스킹을 일으킨 표면 목록
 * @param pendingCommandCount 이 뷰 대상 미소화 명령 수
 * @param quarantineConfirmedBy 검역 유지 확인자
 * @param quarantineConfirmedAt 그 시각
 * @param releasedBy 검역 해제자
 * @param releasedAt 그 시각
 * @param generatedTraceUrl 산출 실행의 관측 주소 — 없으면 {@code null}
 * @param cardTargets 값 교정이 지목할 수 있는 카드
 * @param adminEdited 사람이 직접 고친 판인가
 * @param rebuildPending 사실 교정·공개 회차 변경으로 다음 잡에서 다시 만들어질 뷰인가 — 승인 재료가 아니다
 * @param rebuildPendingAt 그 기록 시각. 다시 만들어질 예정이 아니면 {@code null}
 * @param rebuildPendingOrigin 다시 만들어질 까닭 — {@code fact}·{@code reveal}·{@code both}. 예정이 아니면 {@code
 *     null}
 * @param revisitView 대표 판이 사람 수정본인 뷰가 공개 회차 기록에 잡혔거나 잡이 그 대표 판을 붙든 채 남겨 다시 만든 판을 비교해 골라야 하는가 — 승인
 *     재료가 아니다
 */
public record ReviewViewDetailResult(
    String status,
    JsonNode payload,
    int payloadLen,
    Map<String, Boolean> signals,
    Reasons reasons,
    Quality quality,
    Quality sourceQuality,
    String sourceStatus,
    Hallucination hallucination,
    int maskTokenCount,
    List<String> maskedSurfaces,
    long pendingCommandCount,
    String quarantineConfirmedBy,
    Instant quarantineConfirmedAt,
    String releasedBy,
    Instant releasedAt,
    String generatedTraceUrl,
    List<CardTarget> cardTargets,
    boolean adminEdited,
    boolean rebuildPending,
    Instant rebuildPendingAt,
    String rebuildPendingOrigin,
    boolean revisitView) {

  /**
   * 켜진 신호의 사유 셋 — 기록이 없는 축은 {@code null}이고 응답에서는 키가 빠진다.
   *
   * @param harness 하네스 사유
   * @param forwardBleed 전방 누출 사유
   * @param isolation 격리 사유
   */
  public record Reasons(
      HarnessReason harness, ForwardBleedReason forwardBleed, IsolationReason isolation) {}

  /**
   * 하네스 사유 — 지적 목록은 싣지 않는다.
   *
   * @param code 사유 코드
   * @param roundsAttempted 재수리 라운드 수. 기록이 없으면 {@code null}
   * @param repairAdopted 수리본 채택 여부. 기록이 없으면 {@code false}
   */
  public record HarnessReason(String code, Integer roundsAttempted, boolean repairAdopted) {}

  /**
   * 전방 누출 사유.
   *
   * @param evidence 근거 앵커 — 기록이 없으면 빈 목록
   * @param evidenceFacts 미래 사실 번역 — 열이 비어 있으면 {@code null}
   */
  public record ForwardBleedReason(List<Evidence> evidence, List<EvidenceFact> evidenceFacts) {}

  /**
   * 근거 앵커 하나.
   *
   * @param line 줄 번호
   * @param futureOrdinal 미래 회차
   * @param evidenceValid 그 delta의 인용 검증 결과
   */
  public record Evidence(int line, int futureOrdinal, boolean evidenceValid) {}

  /**
   * 미래 사실 하나 — 세 키만.
   *
   * @param futureOrdinal 미래 회차
   * @param source 원천 축
   * @param content 파생 사실 문면
   */
  public record EvidenceFact(int futureOrdinal, String source, String content) {}

  /**
   * 격리 사유.
   *
   * @param code 격리 갈래
   * @param marker 마커 원값. 없으면 빈 문자열
   * @param errors 계약 위반 메시지 뒤에 그 밖의 메시지를 이은 목록. 둘 다 없으면 {@code null}
   */
  public record IsolationReason(String code, String marker, List<String> errors) {}

  /**
   * 자동 심판의 판정.
   *
   * @param decision 판정
   * @param stopReason 정지 사유
   * @param findings 지적 목록. {@code null}은 기록 없음이라 빈 목록과 다르다
   */
  public record Quality(String decision, String stopReason, List<Finding> findings) {}

  /**
   * 지적 하나.
   *
   * @param criterion 채점 기준
   * @param target 지적 대상
   * @param reason 사유
   * @param repairNote 고치는 법. 비어 있으면 {@code null}
   */
  public record Finding(String criterion, String target, String reason, String repairNote) {}

  /**
   * 환각 자문.
   *
   * @param reasonCode 자문 사유 코드
   * @param count 환각 delta 수. 없으면 {@code null}
   * @param claims 발췌 전부. 없으면 빈 목록
   */
  public record Hallucination(String reasonCode, Integer count, List<String> claims) {}

  /**
   * 값 교정이 지목할 수 있는 카드.
   *
   * @param viewPath 게시본 안 경로
   * @param editableFields 고칠 수 있는 필드
   * @param foldKey 카드를 낸 사실의 접기 키(읽기 전용). 없으면 {@code null}
   * @param factPath 사실 본문 안 자리(읽기 전용). 없으면 {@code null}
   * @param episodeOrdinal 사실이 사는 회차(읽기 전용). 없으면 {@code null}
   * @param factCardCount 같은 뷰에서 같은 사실이 낸 카드 수 — 이 카드 포함
   * @param sourceEditable 원천 사실 값 교정이 가능한가
   * @param removable 카드 삭제가 가능한가
   * @param sources 카드를 만든 회차별 사실(회차 오름차순). 출처가 아직 없으면 {@code null}
   */
  public record CardTarget(
      String viewPath,
      List<String> editableFields,
      String foldKey,
      String factPath,
      Integer episodeOrdinal,
      int factCardCount,
      boolean sourceEditable,
      boolean removable,
      List<CardSource> sources) {}

  /**
   * 카드를 만든 회차별 사실 하나.
   *
   * @param foldKey 그 사실의 저장 접기 키 — 카드의 접기 키와 다를 수 있다
   * @param episodeOrdinal 그 사실이 사는 회차
   * @param factPath 그 회차 사실 본문 안 자리
   * @param fields 그 사실의 값 중 카드에 실제로 보이는 필드의 영어 값
   */
  public record CardSource(
      String foldKey, int episodeOrdinal, String factPath, Map<String, Object> fields) {}
}
