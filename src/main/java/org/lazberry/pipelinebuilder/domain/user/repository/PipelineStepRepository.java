package org.lazberry.pipelinebuilder.domain.user.repository;

import org.lazberry.pipelinebuilder.domain.pipeline.Pipeline;
import org.lazberry.pipelinebuilder.domain.pipeline.PipelineStep;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

@SuppressWarnings("NullableProblems")
public interface PipelineStepRepository extends JpaRepository<PipelineStep, Long> {
	List<PipelineStep> findByPipelineOrderByStepOrderAsc(Pipeline pipeline);

	@Modifying
	@Query("DELETE FROM PipelineStep ps WHERE ps.pipeline = :pipeline")
	void deleteByPipeline(@Param("pipeline") Pipeline pipeline);
}
