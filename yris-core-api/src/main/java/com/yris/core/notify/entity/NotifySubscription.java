package com.yris.core.notify.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 같이보기 알림 신청 한 건.
 *
 * <p><strong>이 엔티티로는 쓰지 않는다.</strong> 쓰기는 리포지토리의 네이티브 {@code ON CONFLICT DO NOTHING} upsert 단일 경로다
 * — 엔티티 영속화로 쓰면 중복 신청이 멱등 흡수 대신 제약 위반 예외로 터져 계약(신규·중복 무차별 202)이 깨진다. 이 클래스는 테이블 형태의 자바 측 선언이자
 * Spring Data 리포지토리의 앵커다.
 *
 * <p>계정 참조 필드가 없다 — 신청은 계정과 무관하다(비로그인 허용 · 1차에 계정으로 읽는 경로 없음 · D-32). 상태 필드도 없다 — 수집 → (수동)발송이라 상태
 * 머신이 없다(ARCH §4.7).
 */
@Entity
@Getter
@Table(name = "notify_subscription")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotifySubscription {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 신청 목적. 1차는 {@code 'cowatch'} 하나이고 서버가 고정 주입한다(클라이언트 미전송 — ARCH §6 LD-14). */
  @Column(name = "purpose")
  private String purpose;

  /**
   * 정규화된 평문 이메일(2026-07-24 스키마 리뷰 — 암호화 취소). {@code UNIQUE(purpose, email)}의 구성 컬럼이라 이 값이 곧 dedup
   * 키다 — 정규화 규칙은 서비스 소유({@code EmailNormalizer}).
   */
  @Column(name = "email")
  private String email;

  /**
   * 최초 신청 시각. 원천은 DB {@code DEFAULT now()}다(장부 SD-11) — {@code insertable = false}로 받아만 오고, 중복 재전송은
   * {@code DO NOTHING}이라 이 값이 보존된다.
   */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;
}
