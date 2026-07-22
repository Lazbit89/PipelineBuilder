package org.lazberry.pipelinebuilder.domain.pipeline.repository;

import org.jetbrains.annotations.NotNull;
import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface PipelineRepository extends JpaRepository<@NotNull Pipeline, @NotNull Long> {
	boolean existsByName(String name);
}
