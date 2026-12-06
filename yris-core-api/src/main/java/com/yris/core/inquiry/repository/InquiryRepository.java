package com.yris.core.inquiry.repository;

import com.yris.core.inquiry.entity.Inquiry;
import org.springframework.data.jpa.repository.JpaRepository;

/** 접수 저장 전용 — 목록·상세·상태 전환은 어드민 서버가 자기 저장소로 한다. */
public interface InquiryRepository extends JpaRepository<Inquiry, Long> {}
