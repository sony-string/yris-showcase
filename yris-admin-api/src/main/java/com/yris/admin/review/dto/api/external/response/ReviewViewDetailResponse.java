package com.yris.admin.review.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 검수 상세 — 판정 재료 전부를 한 응답에 싣는다.
 *
 * <p><strong>값이 없는 자리는 {@code null}로 실린다</strong>(화면의 스키마가 그것을 기다린다). 예외가 하나 있다 — 켜진 신호의 사유({@link
 * Reasons})는 사유가 없으면 <strong>키 자체가 없다</strong>. 화면이 «사유 없음»과 «사유 결손»을 같은 자리로 그리지 않기 때문이다.
 *
 * <p>게이트 통과 2값은 싣지 않는다 — 계약 뷰에 열이 없고, 화면은 그 결손을 «미상»으로 읽는다(미상은 미통과가 아니다).
 *
 * @param status 뷰 상태
 * @param payload 게시본 봉투째 — 프리뷰와 원본 JSON이 같은 값을 쓴다. 인물 관계도의 이미지 키만 완성 주소로 바뀐다
 * @param payloadLen 본문을 텍스트로 편 문자 수
 * @param signals 위험 신호 6종 — 켜진 것만 판단 항목이 된다
 * @param reasons 켜진 신호의 사유. 없으면 키가 아예 없다
 * @param quality 자동 심판의 판정(참고 축)
 * @param sourceQuality 원어(EN) 형제 판의 판정 — 번역 행 전용. 원어 행은 {@code null}
 * @param sourceStatus 원어 형제 활성 판의 상태 — 번역 행 전용 승인 가드 재료. 원어 행·형제 부재는 {@code null}
 * @param hallucination 환각 자문(비차단). 기록이 없으면 {@code null}
 * @param maskTokenCount 게시본에 남은 마스킹 토큰 수
 * @param maskedSurfaces 그 마스킹을 일으킨 표면 목록
 * @param pendingCommandCount 이 뷰 대상 미소화 명령 수 — 승인 가드 재료
 * @param quarantineConfirmedBy 검역 유지를 확인한 어드민. 없으면 {@code null}
 * @param quarantineConfirmedAt 그 확인 시각
 * @param releasedBy 검역을 푼 어드민. 없으면 {@code null}
 * @param releasedAt 그 해제 시각
 * @param generatedTraceUrl 이 행을 낸 실행의 관측 주소 — 서버가 완성해 내린다. 없으면 {@code null}
 * @param cardTargets 값 교정이 지목할 수 있는 카드
 * @param adminEdited 사람이 직접 고친 판인가 — 정체 표시일 뿐 위험 신호가 아니다
 * @param rebuildPending 사실 교정·공개 회차 변경으로 다음 잡에서 다시 만들어질 뷰인가 — 표시일 뿐 승인을 막지 않는다
 * @param rebuildPendingAt 그 기록 시각. 다시 만들어질 예정이 아니면 {@code null}
 * @param rebuildPendingOrigin 다시 만들어질 까닭 — {@code fact}·{@code reveal}·{@code both}. 예정이 아니면 {@code
 *     null}
 * @param revisitView 대표 판이 사람 수정본인 뷰가 공개 회차 기록에 잡혔거나 잡이 그 대표 판을 붙든 채 남겨 다시 만든 판을 비교해 골라야 하는가 —
 *     신호·승인 판정에는 들지 않는다
 */
public record ReviewViewDetailResponse(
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
   * 켜진 신호의 사유 — 기록이 없는 축은 <strong>키가 없다</strong>.
   *
   * @param harness 하네스 신호 사유
   * @param forwardBleed 전방 누출 신호 사유
   * @param isolation 격리 사유
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Reasons(
      HarnessReason harness, ForwardBleedReason forwardBleed, IsolationReason isolation) {}

  /**
   * 하네스 사유 — 지적 목록은 싣지 않는다. 마지막 수리 라운드 기록이라 게시본과 어긋날 수 있고, 지적의 단일 소스는 품질 판정이다.
   *
   * @param code 사유 코드(계약 어휘 그대로)
   * @param roundsAttempted 실제로 돈 재수리 라운드 수. 기록이 없으면 {@code null}
   * @param repairAdopted 수리본이 게시본이 됐는가. 기록이 없으면 {@code false}
   */
  public record HarnessReason(String code, Integer roundsAttempted, boolean repairAdopted) {}

  /**
   * 전방 누출 사유.
   *
   * @param evidence 근거 앵커 — 인용 검증 결과를 각 앵커에 복사한다. 기록이 없으면 빈 목록
   * @param evidenceFacts 미래 사실의 번역 문면 — 검수자가 1순위로 읽는 근거. 기록이 없으면 {@code null}
   */
  public record ForwardBleedReason(List<Evidence> evidence, List<EvidenceFact> evidenceFacts) {}

  /**
   * 근거 앵커 하나.
   *
   * @param line 미래 자막의 줄 번호
   * @param futureOrdinal 앞질러 인용된 미래 회차
   * @param evidenceValid 인용 검증 통과 여부 — 같은 delta의 값이 각 앵커에 복사된다
   */
  public record Evidence(int line, int futureOrdinal, boolean evidenceValid) {}

  /**
   * 미래 사실 하나 — 좌표·발췌줄·사유 코드 갈래는 싣지 않는다. 검수자에게 내부 상태를 읽히는 부담만 늘고 판단을 바꾸지 않는다.
   *
   * @param futureOrdinal 그 사실이 사는 미래 회차
   * @param source 사실의 원천 축
   * @param content 그 줄에서 파생된 저장 사실(자막 원문 아님)
   */
  public record EvidenceFact(int futureOrdinal, String source, String content) {}

  /**
   * 격리 사유.
   *
   * @param code 격리 갈래 — 어드민이 할 일이 갈래마다 다르다
   * @param marker 격리 마커 원값. 기록이 없으면 빈 문자열
   * @param errors 계약 위반 메시지 뒤에 그 밖의 실패 메시지를 이은 한 목록. 둘 다 없으면 {@code null}
   */
  public record IsolationReason(String code, String marker, List<String> errors) {}

  /**
   * 자동 심판의 판정 — 실패해도 상태를 내리지 않는 참고 축이다.
   *
   * @param decision {@code pass}·{@code fail}. 미채점·무판정은 {@code null}
   * @param stopReason 채점이 멈춘 사유
   * @param findings 기준별 지적. {@code null}은 채점 기록 자체가 없다는 뜻이라 빈 목록과 다르다
   */
  public record Quality(String decision, String stopReason, List<Finding> findings) {}

  /**
   * 지적 하나.
   *
   * @param criterion 채점 기준
   * @param target 지적 대상 지점
   * @param reason 왜 문제인가
   * @param repairNote 고치는 법. 비어 있으면 {@code null}
   */
  public record Finding(String criterion, String target, String reason, String repairNote) {}

  /**
   * 환각 자문 — 게시를 막지 않아 신호 짝이 없다.
   *
   * @param reasonCode 자문 사유 코드
   * @param count 환각 판정이 선 delta 수. 기록에 없으면 {@code null}
   * @param claims 무근거라 지목된 발췌 전부를 순서대로 이은 목록. 없으면 빈 목록
   */
  public record Hallucination(String reasonCode, Integer count, List<String> claims) {}

  /**
   * 값 교정이 지목할 수 있는 카드.
   *
   * <p>근원 사실 축(접기 키·사실 경로·회차)은 읽기 전용이다. 근원 방식 적재에 화면이 실어 보내지 않는다 — 서버가 카드 경로로 다시 읽어 채운다.
   *
   * @param viewPath 게시본 안 그 카드의 위치 — 명령에 그대로 되돌려 보낸다
   * @param editableFields 고칠 수 있는 필드. 비어 있으면 여기서 고칠 수 없는 카드다
   * @param foldKey 카드를 낸 원천 사실의 접기 키. 없으면 {@code null}
   * @param factPath 원천 사실 본문 안 그 카드의 자리. 없으면 {@code null}
   * @param episodeOrdinal 원천 사실이 사는 회차. 없으면 {@code null}
   * @param factCardCount 이 뷰에서 같은 원천 사실이 낸 카드 수(이 카드 포함) — 삭제하면 함께 사라지는 수다
   * @param sourceEditable 원천 사실 값 교정이 가능한가 — 접기 키와 고칠 필드가 있을 때만 참(언어 무관 — 새 값은 영어로 받는다)
   * @param removable 카드 삭제가 가능한가 — 접기 키가 있고 재개전 카드가 아닐 때만 참(언어 무관)
   * @param sources 카드를 만든 회차별 사실(회차 오름차순) — 원천 사실 고치기가 그중 하나를 순번으로 고른다. 출처가 아직 없으면 {@code null}이고
   *     원천 사실 고치기가 닫힌다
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
   * 카드를 만든 회차별 사실 하나(읽기 전용).
   *
   * @param foldKey 그 사실의 저장 접기 키 — 카드의 접기 키와 다를 수 있다
   * @param episodeOrdinal 그 사실이 사는 회차
   * @param factPath 그 회차 사실 본문 안 자리
   * @param fields 그 사실의 값 중 카드에 실제로 보이는 필드의 영어 값
   */
  public record CardSource(
      String foldKey, int episodeOrdinal, String factPath, Map<String, Object> fields) {}
}
