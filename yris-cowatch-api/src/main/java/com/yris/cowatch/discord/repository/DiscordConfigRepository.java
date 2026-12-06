package com.yris.cowatch.discord.repository;

import com.yris.cowatch.discord.entity.DiscordConfig;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DiscordConfigRepository extends JpaRepository<DiscordConfig, Short> {}
