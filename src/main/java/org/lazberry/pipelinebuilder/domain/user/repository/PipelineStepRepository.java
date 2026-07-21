package org.lazberry.pipelinebuilder.domain.user.repository;

import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.PipelineStep;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

@SuppressWarnings("NullableProblems")
public interface PipelineStepRepository extends JpaRepository<PipelineStep, Long> {
	List<PipelineStep> findByPipelineOrderByStepOrderAsc(Pipeline pipeline);
	void deleteByPipeline(Pipeline pipeline);
}
