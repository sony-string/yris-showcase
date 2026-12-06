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
 * {@code yris_core.translation} — 저작 텍스트의 언어별 값. 언어가 행이 아니라 <strong>컬럼</strong>이다.
 *
 * <p>작품 등록(FDH-135)이 이 표에 넣는 것은 <strong>빈 행 하나</strong>뿐이다. 어드민은 작품 제목을 저장하지 않고(PRD NFR-4 — 제목의 원천은
 * 파이프라인이다) {@code anime.title_translation_id}가 {@code NOT NULL}이라, 가리킬 행은 있어야 하지만 그 안은 비어 있어야 한다.
 * 언어 컬럼이 전부 nullable이고 제약이 not-blank뿐이라 빈 행이 스키마를 위반하지 않는다 — 그래서 이 스토리에 마이그레이션이 없다.
 *
 * <p><strong>언어 컬럼은 셋이다</strong> — {@code ko_text}·{@code en_text}·{@code jp_text}. 마지막 하나는 원제를 담는
 * 자리이고, 그 컬럼을 세우는 마이그레이션의 소유자는 이 레포가 아니라 {@code yris-core-api}다(D-43 「새 지원 언어 = ALTER TABLE 1회」).
 * 없는 컬럼을 필드로 두면 매핑은 통과하고 <strong>첫 조회에서</strong> 터지므로, 그 마이그레이션이 실재하는 체크아웃이 이 매핑의 전제다
 * (SPEC-FDH-146-publish-be §6.3).
 *
 * <p>{@code jp_text}가 <strong>서빙 언어로 노출되지는 않는다</strong>(D-26 1차 언어 = en+ko). 어드민이 이 칸을 채우는 이유는 원제가
 * 파이프라인 수집분에 실려 오기 때문이고, 저장해 두지 않으면 다음 소비자가 다시 수집해야 한다.
 *
 * <p>고아 회수는 DB 트리거가 한다 — 부모(작품·섹션·항목)가 놓아 주면 이 행도 사라진다.
 */
@Entity
@Table(name = "translation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Translation {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "ko_text")
  private String koText;

  @Column(name = "en_text")
  private String enText;

  /** 일본어 값 — 작품 원제가 여기 실린다. 서빙 언어로는 아직 나가지 않는다(D-26 범위 밖). */
  @Column(name = "jp_text")
  private String jpText;

  /** 언어 컬럼이 전부 빈 행 — 작품 등록(FDH-135)의 형태. 값을 채우는 것은 파이프라인 몫이다. */
  public static Translation empty() {
    return new Translation();
  }

  /**
   * 값을 실은 행 — 큐레이션 저작(FDH-147)의 형태. 저작 텍스트는 어드민이 소유하는 값이라 이 표의 내용을 직접 만들고 고치는 두 번째 소비자가 생겼다.
   *
   * @param koText 한국어 값. 미저작이면 null — 공백만 든 값은 not-blank CHECK에 걸리므로 공백 접기는 호출부 몫이다
   * @param enText 영문 값. 규칙은 같다
   */
  public static Translation authored(String koText, String enText) {
    Translation translation = new Translation();
    translation.koText = koText;
    translation.enText = enText;
    return translation;
  }

  /**
   * 저작 텍스트를 새 값으로 바꾼다. 포인터는 그대로 두고 내용만 갱신하는 것이 fresh-mint 1:1의 갱신 방식이다.
   *
   * @param koText 한국어 값 — 미저작 null·공백 접기 규칙은 {@link #authored(String, String)}와 같다
   * @param enText 영문 값
   */
  public void updateTexts(String koText, String enText) {
    this.koText = koText;
    this.enText = enText;
  }

  /**
   * <strong>비어 있는 언어 열만</strong> 채운다 — 값이 든 열은 한 글자도 건드리지 않는다.
   *
   * <p>메타 게시(FDH-183)가 쓰는 형태다. 재실행이 «더하기만» 하는 연산이라(ARCH-FDH-146 §4.3 불변식 6) 수집분이 수기 교정을 덮으면 안 된다 —
   * 어드민이 고쳐 둔 제목을 다음 메타 게시가 옛 값으로 되돌리는 것이 정확히 그 사고다. {@link #updateTexts(String, String)}와 갈리는 축이
   * 그것 하나다: 저쪽은 «이 값으로 확정하라»이고 이쪽은 «비어 있으면 채워라»다.
   *
   * <p>공백만 든 값은 넘기지 않는다 — not-blank CHECK에 걸린다. 접기는 호출부 몫이고, 여기서는 {@code null}만 «비었다»로 본다.
   *
   * @param koText 한국어 후보. {@code null}이면 이 열은 그대로 둔다
   * @param enText 영문 후보. 규칙은 같다
   * @param jpText 일본어 후보. 규칙은 같다
   * @return 실제로 채운 열이 하나라도 있으면 {@code true}
   */
  public boolean fillMissingTexts(String koText, String enText, String jpText) {
    boolean changed = false;
    if (this.koText == null && koText != null) {
      this.koText = koText;
      changed = true;
    }
    if (this.enText == null && enText != null) {
      this.enText = enText;
      changed = true;
    }
    if (this.jpText == null && jpText != null) {
      this.jpText = jpText;
      changed = true;
    }
    return changed;
  }
}
