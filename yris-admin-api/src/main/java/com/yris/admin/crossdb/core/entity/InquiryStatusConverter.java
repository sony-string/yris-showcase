package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/**
 * {@link InquiryStatus} ↔ 데이터베이스 문자열.
 *
 * <p>하이픈이 든 계약값이라 {@code @Enumerated(EnumType.STRING)}으로는 매핑되지 않는다({@link BlockTypeConverter}와 같은
 * 사정이고 이유도 같다 — {@code ORDINAL}은 상수 순서가 곧 의미라 애초에 선택지가 아니다).
 *
 * <p>어휘 밖 값을 읽으면 예외를 던진다. 그 상태는 DB CHECK 를 우회한 쓰기가 있었다는 뜻이라, 조용히 건너뛰면 그 사실이 영영 드러나지 않는다.
 */
@Converter(autoApply = true)
public class InquiryStatusConverter implements AttributeConverter<InquiryStatus, String> {

  @Override
  public String convertToDatabaseColumn(InquiryStatus attribute) {
    return attribute == null ? null : attribute.code();
  }

  @Override
  public InquiryStatus convertToEntityAttribute(String dbData) {
    if (dbData == null) {
      return null;
    }
    return InquiryStatus.tryFrom(dbData)
        .orElseThrow(
            () -> new IllegalStateException("문의 상태 어휘 밖의 값이 저장돼 있다: %s".formatted(dbData)));
  }
}
