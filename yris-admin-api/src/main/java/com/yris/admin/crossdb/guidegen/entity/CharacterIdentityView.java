package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_character_identity} — 인물 엔티티 1행. 묶인 엔티티도 제 행을 갖는다.
 *
 * <p><strong>한 사람 한 행이 아니다.</strong> 대표 엔티티({@link #rootEntityId})로 묶어 인물 행을 만드는 것은 어드민 몫이고, 출연
 * 짝·후보·신호 3종·초상 열은 <strong>대표 행에만</strong> 값이 선다 — 생성기가 대표만 기록하므로 묶인 엔티티 행의 그 열은 비어 있거나 거짓이다.
 *
 * <p>{@code @Id}가 좁힘 없이 유일한 근거: 행의 축이 엔티티 표의 기본 키이고 붙는 조인(신호 표·사실 수 집계·등재·나누기 규칙 양쪽)이 전부 그 키나 그 키를
 * 포함한 유일 키로 붙어 행이 불어나지 않는다. {@code @Immutable} 규율의 근거는 {@link OnboardingRegistrationView}에 있다.
 *
 * <p>{@code jsonb} 두 칸은 {@link AdminActivityView}와 같은 이유로 원문 문자열로 든다 — 푸는 것은 읽는 쪽이다. 병합 간선({@code
 * merged_into})은 매핑하지 않는다. 화면이 묻는 것은 «누구의 무리인가»이고 그 답이 이미 대표 열에 있다.
 */
@Entity
@Immutable
@Table(name = "v_character_identity", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CharacterIdentityView {

  @Id
  @Column(name = "entity_id")
  private String entityId;

  @Column(name = "anime_id", nullable = false)
  private Long animeId;

  /** 묶음 간선을 끝까지 따라간 대표. 묶이지 않았거나 사슬이 끊긴 엔티티는 자기 자신이다. */
  @Column(name = "root_entity_id", nullable = false)
  private String rootEntityId;

  /** 이 엔티티를 묶은 쪽 — 정합 갈래 여럿과 어드민. 묶이지 않은 엔티티는 {@code null}이다. 닫힌 열거로 받지 않는다. */
  @Column(name = "merge_origin")
  private String mergeOrigin;

  /** 정합이 이 엔티티의 묶음을 다시 바꾸지 못하게 잠갔는가 — 어드민의 묶기·풀기가 잠근다. */
  @Column(name = "merge_locked", nullable = false)
  private boolean mergeLocked;

  /** 이름이 확실한 인물인가. 서술 지칭으로 임시 등록된 엔티티는 거짓이고 출연 목록 지정 대상이 아니다. */
  @Column(name = "confident", nullable = false)
  private boolean confident;

  @Column(name = "name_class")
  private String nameClass;

  /** 사람이 정한 출연 목록 짝 — AniList 캐릭터 번호이거나 「해당 없음」({@code none})이다. 정한 적 없으면 {@code null}이다. */
  @Column(name = "cast_designation")
  private String castDesignation;

  /** 철회되지 않은 등재의 한국어 표기. 등재가 없거나 표기를 확보하지 못했으면 {@code null}이다. */
  @Column(name = "display_ko")
  private String displayKo;

  /** 이름 행 전부의 JSON 배열 원문 — 공개 회차와 무관하게 전부 실린다. 원소 키는 계약 표기 그대로다. */
  @Column(name = "names", nullable = false)
  private String names;

  /** 저장 키가 이 엔티티인 활성 판 사실 수. 묶여 있던 동안 들어온 사실은 대표 쪽에 실린다. */
  @Column(name = "fact_count", nullable = false)
  private int factCount;

  /** 마지막 반영 실행의 출연 짝 — AniList 캐릭터 번호. 대표 행에만 선다. */
  @Column(name = "cast_match")
  private String castMatch;

  /** 짝의 근거({@code real}·{@code alias}·{@code admin}). 짝이 없으면 {@code null}이다. */
  @Column(name = "cast_match_kind")
  private String castMatchKind;

  /** 짝이 없을 때 이름이 걸린 출연 목록 행 번호들의 JSON 배열 원문. 대표 행에만 선다. */
  @Column(name = "cast_candidates", nullable = false)
  private String castCandidates;

  @Column(name = "cast_unmatched", nullable = false)
  private boolean castUnmatched;

  @Column(name = "cast_dropped", nullable = false)
  private boolean castDropped;

  /** 이 인물에 붙는 초상의 AniList 캐릭터 번호. 초상이 없으면 {@code null}이다. */
  @Column(name = "portrait_cast")
  private String portraitCast;

  /** 마지막 반영 실행이 계산한 초상 공개 회차. 정할 수 없었으면 {@code null}이다. */
  @Column(name = "portrait_reveal")
  private Integer portraitReveal;

  @Column(name = "portrait_gap", nullable = false)
  private boolean portraitGap;

  /** 정합 의심 사유 — 빈 배열이면 의심이 없다. */
  @Column(name = "suspicion_reasons", nullable = false)
  private String[] suspicionReasons;

  /** 신호를 기록한 반영 실행 시각. 기록 전이거나 대표가 아니면 {@code null}이다. */
  @Column(name = "observed_at")
  private Instant observedAt;

  /** 이 엔티티에 걸린 나누기 규칙의 기준 회차 — 이 회차부터 그 이름이 새 인물로 간다. 규칙이 없으면 {@code null}이다. */
  @Column(name = "split_from_episode")
  private Integer splitFromEpisode;

  /** 그 규칙이 만든 새 인물. 규칙이 없으면 {@code null}이다. */
  @Column(name = "split_into")
  private String splitInto;

  /** 이 엔티티가 나누기로 생긴 새 인물이면 그 원래 엔티티. 아니면 {@code null}이다. */
  @Column(name = "split_source")
  private String splitSource;

  /** 정합 의심 사유 목록. 매핑된 값이 없으면 빈 목록이다. */
  public List<String> getSuspicionReasons() {
    return suspicionReasons == null ? List.of() : List.of(suspicionReasons);
  }
}
