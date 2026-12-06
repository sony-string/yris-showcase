package com.yris.core.curation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 저작·소싱 텍스트 한 덩어리의 언어별 값.
 *
 * <p><strong>언어가 행이 아니라 컬럼</strong>이라 언어 해소가 조인 조건이 아니라 SELECT 절의 컬럼 선택이고, 별도 앵커 테이블이 없다 — 부모의 포인터가
 * 곧 {@code translation.id}다.
 *
 * <p><strong>부모↔번역은 어느 방향도 JPA 연관으로 매핑하지 않는다.</strong> 부모가 드는 것은 스칼라 {@code Long} 포인터이고, 이 엔티티는 부모로
 * 나가는 역방향 연관을 갖지 않는다. 연관을 두면 JPA의 cascade·orphanRemoval과 DB의 번역 GC 트리거가 회수를 다퉈 {@code
 * StaleStateException}이 확정 발생하고, 역방향까지 열면 GC 트리거가 부모 행을 건드릴 경로까지 생긴다. 조회는 항상 부모 → 포인터 → 번역 단방향이다.
 * (강제: ArchUnit 큐레이션 룰 — {@code yris-docs/context/backend/backend-module.md})
 *
 * <p>두 언어 컬럼 모두 NULL을 허용한다 — draft 단계에서 한 언어만 먼저 채우는 저작 흐름 때문이다. 게시 시점의 완전성은 DB가 아니라 어드민 게시 게이트가
 * 진다.
 */
@Entity
@Getter
@Table(name = "translation")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Translation {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "ko_text")
  private String koText;

  @Column(name = "en_text")
  private String enText;
}
