package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.SlackNotifyConfig;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_cowatch.slack_notify_config} 접근 — 행은 {@link SlackNotifyConfig#ROW_ID} 하나뿐이다. */
public interface SlackNotifyConfigRepository extends JpaRepository<SlackNotifyConfig, Short> {}
