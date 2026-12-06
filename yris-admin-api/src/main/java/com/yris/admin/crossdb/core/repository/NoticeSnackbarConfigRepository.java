package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.NoticeSnackbarConfig;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_core.notice_snackbar_config} 접근 — 행은 {@link NoticeSnackbarConfig#ROW_ID} 하나뿐이다. */
public interface NoticeSnackbarConfigRepository
    extends JpaRepository<NoticeSnackbarConfig, Short> {}
