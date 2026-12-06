package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_song_link} — 한 작품의 삽입곡 외부 링크(YouTube·Spotify) 1건.
 *
 * <p>모수는 링크 <strong>전량</strong>이라 대기 큐가 아니다 — 승인·기각·수기·수기 대기·사멸 행이 모두 실린다. 이 서버는 상태를 판정하지 않고 전량을
 * 통과시키며, 자리 5상태·잔량 판정은 화면 몫이다(ARCH-FDH-141 §6 LD-2).
 *
 * <p>상태·재검증 상태를 문자열로 다룬다 — 어휘의 소유자가 계약이라 값이 늘 수 있고, 닫힌 열거로 받으면 그 순간 정상 데이터를 읽다가 터진다({@link
 * AdminActivityView}의 명령 유형과 같은 규율).
 *
 * <p>{@code @Immutable}·{@code @Id} 규율의 근거는 {@link OnboardingRegistrationView}에 있다 — 백킹 표의 기본
 * 키(UUID)라 식별자가 좁힘 없이 유일하다.
 */
@Entity
@Immutable
@Table(name = "v_song_link", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SongLinkView {

  @Id
  @Column(name = "link_id")
  private UUID linkId;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  /** 링크가 가리키는 곡의 논리 키 — 곡 delta의 fold 키라 자리(곡×플랫폼) 판별의 곡 축이다. */
  @Column(name = "song_key", nullable = false)
  private String songKey;

  /** 검수 화면에 표시하는 곡명 — 자체 수집한 곡 목록에서 온 값이지 검색 응답의 사본이 아니다. */
  @Column(name = "song_title", nullable = false)
  private String songTitle;

  /** 곡의 아티스트. 미상이면 비어 있다. */
  @Column(name = "artist")
  private String artist;

  @Column(name = "platform", nullable = false)
  private String platform;

  /** 재생 페이지 주소. 사멸({@code removed}) 행과 수기 대기 행은 식별자 파기·부재로 비어 있다. */
  @Column(name = "url")
  private String url;

  /** 결정론 매칭 점수. 사람이 직접 넣은 행과 수기 대기 행은 점수가 없다. */
  @Column(name = "match_score")
  private BigDecimal matchScore;

  @Column(name = "status", nullable = false)
  private String status;

  @Column(name = "last_verified_at", nullable = false)
  private Instant lastVerifiedAt;

  /** 다음 재검증 기한 — 플랫폼별 임계가 이미 반영된 값이라 판정은 기한 비교 하나다. */
  @Column(name = "verify_due_at", nullable = false)
  private Instant verifyDueAt;

  /** 재검증 상태 산출값({@code ok}·{@code due}·{@code failed}) — 저장 컬럼이 아니라 조회 시각 기준이다. */
  @Column(name = "verify_state", nullable = false)
  private String verifyState;

  /** 플랫폼 접근이 막혀 수기 모드로 돌고 있는가 — Spotify 차단 강등의 표지다. */
  @Column(name = "platform_degraded", nullable = false)
  private boolean platformDegraded;
}
