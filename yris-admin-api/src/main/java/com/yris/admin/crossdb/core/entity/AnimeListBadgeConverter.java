package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link AnimeListBadge} ↔ 데이터베이스 문자열. {@code null}은 «강조 없음»이라 양방향 모두 그대로 지난다.
 *
 * <p>계약값 {@code new}가 Java 예약어라 {@code @Enumerated(EnumType.STRING)}으로는 매핑되지 않는다.
 *
 * <p>어휘 밖 값을 읽으면 예외를 던진다. 그 상태는 DB CHECK 를 우회한 쓰기가 있었다는 뜻이라, 조용히 건너뛰면 그 사실이 영영 드러나지 않는다.
 */
@Converter(autoApply = true)
public class AnimeListBadgeConverter implements AttributeConverter<AnimeListBadge, String> {

  @Override
  public String convertToDatabaseColumn(AnimeListBadge attribute) {
    return attribute == null ? null : attribute.code();
  }

  @Override
  public AnimeListBadge convertToEntityAttribute(String dbData) {
    if (dbData == null) {
      return null;
    }
    return AnimeListBadge.tryFrom(dbData)
        .orElseThrow(
            () -> new IllegalStateException("목록 강조 어휘 밖의 값이 저장돼 있다: %s".formatted(dbData)));
  }
}
