package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link SourceMappingView}의 논리 키 — 작품·소스·소스측 키 세 값.
 *
 * <p>자막 축({@link SubtitleMappingViewId})과 성분 수가 다르다. 이 표면의 소스측 식별은 <strong>한 값</strong>이고(시즌·번호를 이어
 * 붙인 문자열) 자막 축은 엔트리·파일 두 값이다 — 확정 명령의 대상 키 형태도 그래서 갈린다.
 *
 * <p>{@code @IdClass}인 것과 JPA가 요구하는 형태(공개 기본 생성자 · {@code Serializable} · 값 동등성)의 근거는 {@link
 * SubtitleMappingViewId}에 있다 — 같은 이유로 같은 형태다.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class SourceMappingViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private String source;

  private String sourceKey;
}
