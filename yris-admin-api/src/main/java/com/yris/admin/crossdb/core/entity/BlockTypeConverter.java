package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link BlockType} ↔ 데이터베이스 문자열.
 *
 * <p>{@code @Enumerated(EnumType.STRING)}을 쓸 수 없어 존재한다 — 그 매핑은 상수 이름을 그대로 저장하는데, 이 어휘의 계약값은 하이픈을
 * 포함해 상수 이름이 될 수 없다. 순서에 의존하는 {@code ORDINAL}은 애초에 선택지가 아니다(상수 순서가 바뀌면 기존 행의 의미가 붕괴한다).
 *
 * <p>{@code autoApply}라 이 타입을 쓰는 필드에 따로 붙이지 않아도 적용된다. 발견은 {@code yris_core} EntityManagerFactory가
 * 스캔하는 패키지에 이 클래스가 함께 있기 때문이다.
 *
 * <p>읽기 쪽이 예외를 던지는 것은 의도다. 컬럼에 어휘 밖 값이 들어 있다는 것은 데이터베이스의 값 검사를 우회한 쓰기 경로가 있다는 뜻이라, 조용히 건너뛰면 그 사실이
 * 영영 드러나지 않는다.
 */
@Converter(autoApply = true)
public class BlockTypeConverter implements AttributeConverter<BlockType, String> {

  @Override
  public String convertToDatabaseColumn(BlockType attribute) {
    return attribute == null ? null : attribute.code();
  }

  @Override
  public BlockType convertToEntityAttribute(String dbData) {
    if (dbData == null) {
      return null;
    }
    return BlockType.tryFrom(dbData)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "블록 노출 구성에 표준 10종 밖의 블록 종류가 저장돼 있다: %s".formatted(dbData)));
  }
}
