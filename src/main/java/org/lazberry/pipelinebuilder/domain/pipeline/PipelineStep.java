package org.lazberry.pipelinebuilder.domain.pipeline;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.lazberry.pipelinebuilder.settings.Icon;

@Entity
@Table(name = "pipeline_steps")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PipelineStep {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private @NotNull ProcessStep step;

	@Column(nullable = false)
	private @NotNull Integer stepOrder; //Vertical order

	@Column(nullable = false)
	private @NotNull Icon iconType; //Icon name to show build state

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "pipeline_id", nullable = false)
	private Pipeline pipeline;

	@Builder
	public PipelineStep(ProcessStep step, Integer stepOrder, Icon iconType, Pipeline pipeline) {
		this.step = step;
		this.stepOrder = stepOrder;
		this.iconType = iconType;
		this.pipeline = pipeline;
	}
}
