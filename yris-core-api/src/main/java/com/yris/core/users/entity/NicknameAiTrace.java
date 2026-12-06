package com.yris.core.users.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 닉네임 AI 판정 한 번의 Langfuse 기록 ID — 탈퇴 회원의 기록을 Langfuse에서 지우기 위한 장부다({@code V28}).
 *
 * <p><b>이 엔티티로는 쓰지 않는다.</b> 쓰기는 리포지토리의 네이티브 INSERT와 벌크 삭제뿐이다({@link
 * com.yris.core.users.repository.NicknameAiTraceRepository}). 식별자를 직접 정하는 엔티티를 {@code save}로 넣으면
 * Spring Data가 새 행인지 몰라 조회부터 한다. 이 클래스는 표 형태의 자바 측 선언이자 리포지토리의 앵커다. 칸의 뜻은 V28 머리 주석이 정본이다.
 *
 * <p>회원을 연관이 아니라 스칼라 번호({@code userId})로 든다 — 이 행을 읽어 회원으로 건너가는 경로가 없다.
 */
@Entity
@Table(name = "nickname_ai_trace")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NicknameAiTrace {

  /** Langfuse(OTLP) 트레이스 ID — 소문자 16진 32자리. */
  @Id
  @Column(length = 32)
  private String traceId;

  @Column(nullable = false)
  private Long userId;

  /**
   * 판정 시각 — 서비스 시계의 값을 네이티브 INSERT가 쓴다. 이 엔티티는 쓰지 않으므로 넣기·고치기에서 빼 둔다(감사 시각 칸의 구조 룰과 같은 꼴, {@code
   * CurationArchitectureRulesTest} 룰 ⑤).
   */
  @Column(nullable = false, insertable = false, updatable = false)
  private Instant createdAt;
}
