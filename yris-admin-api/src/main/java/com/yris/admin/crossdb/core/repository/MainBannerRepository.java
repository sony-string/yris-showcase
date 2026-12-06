package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.MainBanner;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_core.main_banner} 접근 — 행 수가 운영자 손으로 만드는 정도라 목록은 전량 읽고 service가 정렬한다. */
public interface MainBannerRepository extends JpaRepository<MainBanner, Long> {}
