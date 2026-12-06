package com.yris.admin.crossdb.core.repository;

import com.yris.admin.crossdb.core.entity.SignupSlackNotifyConfig;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * {@code yris_core.signup_slack_notify_config} 접근 — 행은 {@link SignupSlackNotifyConfig#ROW_ID}
 * 하나뿐이다.
 */
public interface SignupSlackNotifyConfigRepository
    extends JpaRepository<SignupSlackNotifyConfig, Short> {}
