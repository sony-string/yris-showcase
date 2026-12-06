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
 * {@code contract.v_onboarding_registration} — 파이프라인 작품 등록 설정의 <strong>읽기 표면</strong>.
 *
 * <p><strong>{@code @Immutable}은 선택이 아니다.</strong> 빠뜨리면 Hibernate가 더티 체킹으로 뷰에 UPDATE를 시도하고, 그 권한이
 * 없어 <strong>런타임 권한 오류로만</strong> 드러난다. {@code ContractEntityRulesTest}가 빌드 시점으로 앞당긴다.
 *
 * <p><strong>{@code @Id}는 어드민 쪽 가정이다.</strong> 계약 문서가 {@code anime_id}를 <em>"이 표의 유일 키"</em>로 서술하지만
 * 뷰에는 UNIQUE 제약을 걸 수 없어 DB가 막아 주지 않는다 — 유일성이 깨지면 1차 캐시가 서로 다른 행을 합치고 결과만 조용히 틀어진다({@code
 * cross-database.md} 🔴 미결 1). 그래서 {@code OnboardingContractViewUniquenessIT}가 그 가정을 실제 DB로 확인한다.
 *
 * <p><strong>컬럼을 전부 매핑하지 않는다.</strong> 등록·삭제가 쓰는 것은 중복 판정 모수와 행 존재 확인이고, 개요 탭의 등록 설정 카드가 그 위에 표시
 * 축(소스 토글·삽입곡 원천·철회 스탬프)을 더했다. 안 쓰는 컬럼을 미리 매핑하면 그 계약이 바뀔 때 여기가 함께 깨지므로 필요해진 컬럼만 그때 더한다 — 감사 축(마지막으로
 * 쓴 사람·시각)과 철회 사유는 아직 그리는 화면이 없다.
 */
@Entity
@Immutable
@Table(name = "v_onboarding_registration", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OnboardingRegistrationView {

  @Id
  @Column(name = "anime_id")
  private Long animeId;

  /**
   * {@code [{"season": n, "media_id": n}, ...]} 원문.
   *
   * <p>컬럼 타입이 {@code jsonb}인데 필드를 평범한 {@code String}으로 둔다 — <strong>읽기 전용이라 그것으로 충분하다.</strong>
   * 드라이버는 {@code jsonb}를 {@code getString()}으로 그대로 돌려주고, 쓰기 경로가 없으므로 반대 방향의 타입 불일치가 생길 자리가 없다. 해석은
   * service가 한다(어휘·집합 연산은 판정 소유자 몫이다).
   */
  @Column(name = "anilist_media_ids")
  private String anilistMediaIds;

  @Column(name = "tmdb_series_id")
  private Long tmdbSeriesId;

  /**
   * {@code {"subs": 불리언, "anilist_image": 불리언}} 원문 — 수집 채널의 정지 스위치다.
   *
   * <p>키 어휘가 둘로 닫혀 있고 누락 키는 그 어댑터의 기본값(끔)을 뜻한다. 목록 축과 같은 이유로 {@code jsonb}를 문자열로 든다.
   */
  @Column(name = "source_toggles")
  private String sourceToggles;

  /**
   * 삽입곡 목록의 원천 선언 — 소스 토글과 다른 축이다.
   *
   * <p>토글은 수집 채널을 끄는 스위치이고 이 값은 «삽입곡 목록의 원천이 실재한다»는 등록 선언이다. 계약이 값을 늘릴 수 있어 문자열로 나른다.
   */
  @Column(name = "music_source", nullable = false)
  private String musicSource;

  /** 철회 시각. 비어 있으면 등록이 유효하다는 뜻이다. */
  @Column(name = "withdrawn_at")
  private Instant withdrawnAt;

  /** 철회한 어드민 이름. 철회 시각과 항상 함께 서거나 함께 빈다. */
  @Column(name = "withdrawn_by")
  private String withdrawnBy;

  /**
   * 위키 진입점 호스트 — 비어 있으면 <strong>필수 재료 결손</strong>이라 생성 잡이 명시 거부한다.
   *
   * <p>잡 발주 슬라이스가 «실행 가능한가»를 이 값과 아래 블록 선택 둘로 판정한다. 저장은 됐지만 잡을 태울 수 없는 상태가 표현 가능하다는 것이 계약의 의도이므로,
   * 판정은 오류가 아니라 <em>미완성 등록</em>으로 다뤄야 한다.
   */
  @Column(name = "wiki_entrypoint")
  private String wikiEntrypoint;

  /** 생성할 블록 선택 집합. 빈 배열도 필수 재료 결손이다 — 만들 것이 하나도 없는 등록이라는 뜻이다. */
  @Column(name = "block_selection")
  private String[] blockSelection;

  /**
   * 철회 여부 — 뷰가 {@code withdrawn_at IS NOT NULL}로 산출한다.
   *
   * <p>중복 판정 모수는 이 값이 {@code false}인 행뿐이다(SPEC §2 FR-4). 오등록을 지우고 같은 식별자로 다시 올리는 것이 이 스토리의 주
   * 시나리오이므로, 철회분까지 세면 그 경로가 막힌다.
   */
  @Column(name = "is_withdrawn", nullable = false)
  private boolean withdrawn;

  /**
   * 얇은 회차는 자막으로 줄거리 만들기(자막 보충). 켜진 작품만 수집이 회차마다 줄거리 원천을 판정한다.
   *
   * <p>등록 갱신이 전체 덮어쓰기라 편집 화면이 이 값과 아래 회차 지정을 프리필해야 한다 — 그 재료로 매핑한다.
   */
  @Column(name = "use_subtitle", nullable = false)
  private boolean useSubtitle;

  /** 자막으로 지정한 통산 회차(오름차순·중복 없음 — 계약이 접어 저장한다). */
  @Column(name = "subtitle_basis_ordinals", nullable = false)
  private Integer[] subtitleBasisOrdinals;

  /** 「N화 이후」 시작점. 비어 있으면 없다. */
  @Column(name = "subtitle_basis_from")
  private Integer subtitleBasisFrom;

  /**
   * 블록 선택을 불변 목록으로 낸다.
   *
   * <p>배열을 그대로 내주면 호출부가 계약 값을 고칠 수 있다 — 읽기 전용 표면에서 그 여지를 남기지 않는다.
   *
   * @return 매핑된 값이 없으면 빈 목록. 계약상 {@code NOT NULL}이라 빈 배열이 «만들 것 없음»이다
   */
  public List<String> getBlockSelection() {
    return blockSelection == null ? List.of() : List.of(blockSelection);
  }

  /** 자막 지정 회차를 불변 목록으로 낸다 — 블록 선택과 같은 이유다. */
  public List<Integer> getSubtitleBasisOrdinals() {
    return subtitleBasisOrdinals == null ? List.of() : List.of(subtitleBasisOrdinals);
  }
}
