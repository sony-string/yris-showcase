package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.Translation;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * {@code yris_core.translation} 접근.
 *
 * <p>이 스토리가 쓰는 연산은 <strong>빈 행 INSERT 하나</strong>다. 지우는 것은 고아 회수 트리거가 하고, 값을 채우는 것은 FDH-146이라 여기 추가
 * 메서드가 없다.
 */
public interface TranslationRepository extends JpaRepository<Translation, Long> {}
