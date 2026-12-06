package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.DiscordConfig;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code yris_cowatch.discord_config} 접근 — 행은 {@link DiscordConfig#ROW_ID} 하나뿐이다. */
public interface DiscordConfigRepository extends JpaRepository<DiscordConfig, Short> {}
