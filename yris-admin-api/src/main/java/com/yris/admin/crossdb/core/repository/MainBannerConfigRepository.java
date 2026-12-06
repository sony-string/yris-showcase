package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.MainBannerConfig;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_core.main_banner_config} 접근 — 행은 {@link MainBannerConfig#ROW_ID} 하나뿐이다. */
public interface MainBannerConfigRepository extends JpaRepository<MainBannerConfig, Short> {}
