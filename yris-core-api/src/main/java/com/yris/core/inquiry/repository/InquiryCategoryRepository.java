package com.yris.core.inquiry.repository;

import com.yris.core.inquiry.entity.InquiryCategory;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** 카테고리 단건 조회 — 폼 정의·접수가 slug 로 찾는다. 목록은 번역을 조인해야 해서 {@link InquiryCategoryQueryRepository} 몫이다. */
public interface InquiryCategoryRepository extends JpaRepository<InquiryCategory, Long> {

  Optional<InquiryCategory> findBySlug(String slug);
}
