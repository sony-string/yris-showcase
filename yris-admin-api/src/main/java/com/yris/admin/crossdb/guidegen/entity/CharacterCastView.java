package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code contract.v_character_cast} — 출연 목록 1행에 그 초상과 사람이 정한 초상 공개 회차를 붙인 표면.
 *
 * <p><strong>{@link #castId}는 키가 아니다.</strong> 지정·초상 결정이 대상을 고르는 값이지만 AniList 번호가 없는 행은 모두 같은 자리
 * 값({@code r0})을 싣는다. 행을 가르는 것은 출연 목록 표의 기본 키인 (작품, 행 키)다({@link CharacterCastViewId}) — 붙는 조인
 * 둘(초상·공개 회차)도 각자의 기본 키로 붙어 행이 불어나지 않는다. {@code @Immutable} 규율의 근거는 {@link
 * OnboardingRegistrationView}에 있다.
 *
 * <p>별칭 두 칸은 {@code jsonb} 배열을 원문 문자열로 든다 — 근거는 {@link AdminActivityView}와 같다.
 */
@Entity
@Immutable
@Table(name = "v_character_cast", schema = "contract")
@IdClass(CharacterCastViewId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CharacterCastView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /** 출연 목록 행 키 — 이름에서 만든 슬러그라 수집이 표기를 바꾸면 바뀐다. 결정은 이 값이 아니라 {@link #castId}로 대상을 고른다. */
  @Id
  @Column(name = "entity_ref")
  private String entityRef;

  /** AniList 캐릭터 번호 — 지정·초상 결정의 키. 번호가 결측인 행은 숫자가 아닌 자리 값이라 결정 대상이 될 수 없다. */
  @Column(name = "cast_id", nullable = false)
  private String castId;

  @Column(name = "name_full", nullable = false)
  private String nameFull;

  @Column(name = "name_native")
  private String nameNative;

  /** 소스의 비중 분류 — 닫힌 열거로 받지 않는다. 분류가 없으면 빈 문자열이다. */
  @Column(name = "role", nullable = false)
  private String role;

  @Column(name = "alt_names", nullable = false)
  private String altNames;

  @Column(name = "alt_spoiler_names", nullable = false)
  private String altSpoilerNames;

  /** 초상 저장 키. 초상 행이 없거나 아직 올리지 않았으면 {@code null}이다 — 주소로 바꾸는 것은 응답을 만드는 쪽이다. */
  @Column(name = "portrait_key")
  private String portraitKey;

  /** 초상을 실제로 받아 둔 상태인가. */
  @Column(name = "portrait_enabled", nullable = false)
  private boolean portraitEnabled;

  /** 초상이 정체를 드러낼 수 있다고 의심되는가 — 공개 회차를 사람이 정해야 하는 행을 가르는 축이다. */
  @Column(name = "identity_suspect", nullable = false)
  private boolean identitySuspect;

  /** 사람이 정한 초상 공개 회차. 정하지 않았거나 「안 보임」이면 {@code null}이다. */
  @Column(name = "reveal_from")
  private Integer revealFrom;

  /** 사람이 「안 보임」으로 정했는가. */
  @Column(name = "hidden", nullable = false)
  private boolean hidden;
}
