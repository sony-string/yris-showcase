package com.yris.admin.crossdb.core.entity;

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
 * {@code yris_core.season} — 시즌 축. 어드민이 읽고, <strong>메타 게시가 없던 시즌을 세운다</strong>.
 *
 * <p>노출 설정이 이 표를 보는 이유는 하나다: 어드민 회차 목록의 시즌 탭 필터와 각 행의 시즌 번호. 회차 목록 자체는 {@code episode.anime_id}로 걸러
 * 만들고, 시즌을 조인하는 것은 그 두 값이 필요할 때뿐이다.
 *
 * <p>메타 게시(FDH-183)가 쓰기를 연다 — 파이프라인 수집분의 시즌 구간을 서빙 축에 옮기는 것이 그 기능이고, 시즌 행이 없으면 회차를 걸 부모가 없다.
 * <strong>기존 행은 고치지 않는다</strong>: 재실행은 없던 시즌만 INSERT한다(ARCH-FDH-146 §4.3 불변식 6).
 *
 * <p><strong>시즌 축에 노출 상태는 없다.</strong> 실효 노출은 {@code anime ∧ episode} 두 값이고(SD-6), 그 결정에 따라 {@code
 * SPEC-FDH-146-season-axis-cleanup}(FDH-185)이 소유 레포에서 {@code season.publish_status}를 지웠다 ({@code
 * yris-core-api} V15). 그러니 여기에 그 컬럼을 매핑할 자리도 없다.
 *
 * <p>한때 매핑했었다 — 세우는 주체가 되면서 그 컬럼이 {@code NOT NULL}이라 값을 정하지 않고는 INSERT가 성립하지 않았기 때문이다. 컬럼이 사라진 지금은
 * 반대가 됐다: 매핑을 남기면 <strong>엔티티 전량 SELECT가 없는 컬럼을 참조해</strong> 메타 게시가 통째로 죽는다. 지우고 나서도 INSERT는 성립한다 —
 * 컬럼이 아직 살아 있는 스키마에서는 {@code DEFAULT 'opened'}가 같은 값을 채운다.
 *
 * <p>시작 번호({@link #displayStartNumber})는 어드민 「회차」 탭이 고치는 유일한 칸이다(SPEC-FDH-371-api). 메타 게시의 «기존 행을
 * 고치지 않는다»는 회차 축 칸에 대한 규약이고, 이 칸은 표기에만 쓰여 그 대조({@code verifyStoredOrdinals})와 무관하다.
 */
@Entity
@Table(name = "season")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Season {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "anime_id", updatable = false)
  private Long animeId;

  /** 시즌 번호 — 시즌이 없는 작품은 1이다. */
  @Column(name = "season_number", updatable = false)
  private Integer seasonNumber;

  /**
   * 시즌 첫 회차를 사용자에게 몇 화로 적을지 — 0 이상, 기본 1. 표시 번호 = 시즌 안 번호 − 1 + 이 값이고, 식은 조회 SQL에만 있다.
   *
   * <p><strong>INSERT에 싣지 않는다.</strong> 메타 게시가 세우는 시즌은 DB 기본값 1을 받는다 — 앱에 같은 기본값을 두면 두 자리가 갈릴 수 있다.
   * 그래서 방금 세운 엔티티에서는 이 값이 {@code null}이고, 메타 게시는 이 값을 읽지 않는다.
   */
  @Column(name = "display_start_number", insertable = false)
  private Integer displayStartNumber;

  private Season(long animeId, int seasonNumber) {
    this.animeId = animeId;
    this.seasonNumber = seasonNumber;
  }

  /**
   * 파이프라인 수집분에서 확인된 시즌 하나.
   *
   * <p>부모가 먼저 커밋돼야 한다는 규약({@code cross-database.md} §4-4 규칙 2)이 여기에는 적용되지 않는다 — 작품·시즌·회차가 같은 논리 DB의
   * 같은 트랜잭션에 들어가므로 순서만 지키면 된다(D-6).
   *
   * @param animeId 이 시즌이 속한 작품
   * @param seasonNumber 시즌 번호. 시즌을 나누지 않는 작품도 1을 받는다
   */
  public static Season of(long animeId, int seasonNumber) {
    return new Season(animeId, seasonNumber);
  }

  /**
   * 시작 번호를 바꾼다 — 이 칸 하나만 UPDATE된다(나머지 칸은 {@code updatable = false}).
   *
   * <p>0 이상인지는 부르는 쪽이 먼저 보고, DB {@code CHECK}가 마지막 가드다(core-api V36).
   */
  public void changeDisplayStartNumber(int displayStartNumber) {
    this.displayStartNumber = displayStartNumber;
  }
}
